import uuid
from datetime import datetime
from typing import Optional

import asyncpg
from argon2 import PasswordHasher, exceptions as argon2_exceptions

_password_hasher = PasswordHasher()


def hash_password(password: str) -> str:
    return _password_hasher.hash(password)


def verify_password(password: str, password_hash: str) -> bool:
    try:
        return _password_hasher.verify(password_hash, password)
    except argon2_exceptions.VerifyMismatchError:
        return False
    except Exception:
        return False


async def get_user_by_username_or_email(
    db: asyncpg.Connection, username_or_email: str
) -> Optional[asyncpg.Record]:
    """Get user by username or email (case-insensitive via citext)."""
    query = """
        SELECT *
        FROM "user"
        WHERE username = $1 OR email = $1
        LIMIT 1
    """
    return await db.fetchrow(query, username_or_email)


async def get_user_by_id(
    db: asyncpg.Connection, user_id: int
) -> Optional[asyncpg.Record]:
    """Get user by ID."""
    return await db.fetchrow('SELECT * FROM "user" WHERE id = $1', user_id)


# ============================================================================
# Refresh Session Operations (JWT Authentication)
# ============================================================================


async def create_refresh_session(
    db: asyncpg.Connection,
    user_id: int,
    token_hash: str,
    expires_at: datetime,
    user_agent: Optional[str],
    ip: Optional[str],
    family_id: Optional[uuid.UUID] = None,
) -> int:
    """Create a new refresh session and return the session ID.

    Args:
        db: Database connection
        user_id: User ID
        token_hash: SHA-256 hash of the refresh token (never store raw tokens)
        expires_at: Expiration timestamp
        user_agent: Optional user agent string
        ip: Optional IP address
        family_id: Rotation-chain family. Omit to start a NEW family (a fresh
            login / standalone session); rotation passes the parent's family so
            the whole chain shares one id and reuse detection can be scoped to it.

    Returns:
        Session ID
    """
    if family_id is None:
        family_id = uuid.uuid4()
    session_id = await db.fetchval(
        """
        INSERT INTO auth_refresh_session
        (user_id, token_hash, created_at, expires_at, last_used_at, user_agent, ip, family_id)
        VALUES ($1, $2, NOW(), $3, NOW(), $4, $5, $6)
        RETURNING id
        """,
        user_id,
        token_hash,
        expires_at,
        user_agent,
        ip,
        family_id,
    )
    return session_id


async def get_live_session_for_family(
    db: asyncpg.Connection, family_id: uuid.UUID
) -> Optional[asyncpg.Record]:
    """Return the current live (un-revoked, unexpired) token of a rotation family.

    A family has at most one live token — the tip of the rotation chain. Returns
    None once the whole family has been revoked or has expired.
    """
    if family_id is None:
        return None
    return await db.fetchrow(
        """
        SELECT s.*, u.username, u.is_active
        FROM auth_refresh_session s
        JOIN "user" u ON u.id = s.user_id
        WHERE s.family_id = $1
          AND s.revoked_at IS NULL
          AND s.expires_at > NOW()
        ORDER BY s.created_at DESC
        LIMIT 1
        """,
        family_id,
    )


async def revoke_family(db: asyncpg.Connection, family_id: uuid.UUID) -> None:
    """Revoke every live session in a rotation family (one device/session line).

    Used for reuse/theft detection: kills just the affected chain, leaving the
    user's other devices (other families) signed in.
    """
    if family_id is None:
        return
    await db.execute(
        """
        UPDATE auth_refresh_session
        SET revoked_at = NOW()
        WHERE family_id = $1 AND revoked_at IS NULL
        """,
        family_id,
    )


async def get_refresh_session(
    db: asyncpg.Connection, token_hash: str
) -> Optional[asyncpg.Record]:
    """Get refresh session by token hash, joined with user data.
    
    Returns None if:
    - Session doesn't exist
    - Session is revoked (revoked_at is not NULL)
    - Session is expired (expires_at < NOW())
    
    Args:
        db: Database connection
        token_hash: SHA-256 hash of the refresh token
        
    Returns:
        Session record with user data, or None
    """
    row = await db.fetchrow(
        """
        SELECT 
            s.*,
            u.username,
            u.email,
            u.display_name,
            u.is_active
        FROM auth_refresh_session s
        JOIN "user" u ON u.id = s.user_id
        WHERE s.token_hash = $1
          AND s.revoked_at IS NULL
          AND s.expires_at > NOW()
        LIMIT 1
        """,
        token_hash,
    )
    return row


async def get_refresh_session_state(
    db: asyncpg.Connection, token_hash: str
) -> Optional[asyncpg.Record]:
    """Get refresh session by token hash regardless of revocation or expiry.

    Unlike get_refresh_session, this returns revoked/expired sessions so the
    caller can distinguish "unknown token" from "rotated token replayed",
    which is the signal for refresh-token theft detection.
    """
    return await db.fetchrow(
        """
        SELECT
            s.*,
            u.username,
            u.is_active
        FROM auth_refresh_session s
        JOIN "user" u ON u.id = s.user_id
        WHERE s.token_hash = $1
        LIMIT 1
        """,
        token_hash,
    )


async def revoke_refresh_session(db: asyncpg.Connection, token_hash: str) -> None:
    """Revoke a refresh session by setting revoked_at timestamp.
    
    Args:
        db: Database connection
        token_hash: SHA-256 hash of the refresh token
    """
    await db.execute(
        """
        UPDATE auth_refresh_session
        SET revoked_at = NOW()
        WHERE token_hash = $1
        """,
        token_hash,
    )


async def revoke_all_user_sessions(db: asyncpg.Connection, user_id: int) -> None:
    """Revoke all refresh sessions for a user.
    
    Used for:
    - User-initiated "logout all devices"
    - Admin-initiated session revocation
    - Password change (optional)
    
    Args:
        db: Database connection
        user_id: User ID
    """
    await db.execute(
        """
        UPDATE auth_refresh_session
        SET revoked_at = NOW()
        WHERE user_id = $1 AND revoked_at IS NULL
        """,
        user_id,
    )


async def purge_expired_refresh_sessions(db: asyncpg.Connection) -> None:
    """Delete expired refresh sessions.
    
    This should be run periodically (e.g., daily) to clean up old sessions.
    
    Args:
        db: Database connection
    """
    await db.execute(
        """
        DELETE FROM auth_refresh_session
        WHERE expires_at < NOW()
        """
    )


# ============================================================================
# Device-code sign-in (TV app)
# ============================================================================
#
# A device with no keyboard (the TV app) asks for a pair of codes. It keeps the
# long random device code to itself and shows the short user code. A user who
# is already signed in elsewhere types the user code on /activate and approves
# it; the device's next poll then exchanges its device code for an ordinary
# refresh session, once.

# No 0/O, 1/I/L or U/V lookalikes: the code is read off a TV across a room.
USER_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTWXYZ23456789"
USER_CODE_LENGTH = 6


def normalize_user_code(code: str) -> str:
    """Upper-case and drop separators and spaces ("k7q-4mx" -> "K7Q4MX")."""
    return "".join(ch for ch in code.upper() if ch.isalnum())


def format_user_code(code: str) -> str:
    """Group the code for display ("K7Q4MX" -> "K7Q-4MX")."""
    half = len(code) // 2
    return f"{code[:half]}-{code[half:]}"


async def create_device_code(
    db: asyncpg.Connection,
    device_code_hash: str,
    user_code: str,
    expires_at: datetime,
    client_name: Optional[str],
    ip: Optional[str],
) -> None:
    await db.execute(
        """
        INSERT INTO auth_device_code
            (device_code_hash, user_code, client_name, ip, expires_at)
        VALUES ($1, $2, $3, $4, $5)
        """,
        device_code_hash,
        user_code,
        client_name,
        ip,
        expires_at,
    )


async def get_device_code_by_hash(
    db: asyncpg.Connection, device_code_hash: str
) -> Optional[asyncpg.Record]:
    return await db.fetchrow(
        "SELECT * FROM auth_device_code WHERE device_code_hash = $1",
        device_code_hash,
    )


async def get_pending_device_code(
    db: asyncpg.Connection, user_code: str
) -> Optional[asyncpg.Record]:
    """A code a user may still approve or deny: unexpired and undecided."""
    return await db.fetchrow(
        """
        SELECT * FROM auth_device_code
        WHERE user_code = $1
          AND expires_at > NOW()
          AND approved_at IS NULL
          AND denied_at IS NULL
          AND consumed_at IS NULL
        """,
        user_code,
    )


async def purge_expired_device_codes(db: asyncpg.Connection) -> None:
    """Drop codes a day after they expired; the day keeps them for the log."""
    await db.execute(
        "DELETE FROM auth_device_code WHERE expires_at < NOW() - INTERVAL '1 day'"
    )
