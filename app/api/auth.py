from typing import Optional
from datetime import datetime, timezone, timedelta
import ipaddress
import logging
import os
import secrets

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel, EmailStr, Field
from slowapi import Limiter
from slowapi.util import get_remote_address

from app.auth import (
    hash_password,
    verify_password,
    get_user_by_username_or_email,
    create_refresh_session,
    get_refresh_session_state,
    get_live_session_for_family,
    revoke_refresh_session,
    revoke_family,
    revoke_all_user_sessions,
    get_user_by_id,
    USER_CODE_ALPHABET,
    USER_CODE_LENGTH,
    normalize_user_code,
    format_user_code,
    create_device_code,
    get_device_code_by_hash,
    get_pending_device_code,
    purge_expired_device_codes,
)
from app.auth_tokens import (
    create_access_token,
    generate_refresh_token,
    hash_refresh_token,
    REFRESH_COOKIE_NAME,
    REFRESH_TOKEN_TTL_DAYS,
)
from app.api.deps import get_current_admin_user_jwt, get_current_user_jwt
from app.db import get_db
from app.security import get_client_ip, log_security_event

router = APIRouter()
ENV = os.getenv("ENV", "development").lower()
limiter = Limiter(
    key_func=get_remote_address,
    enabled=ENV == "production",
)

# Configuration. Unset means "decide per request" (see _refresh_cookie_secure);
# setting it pins the Secure attribute on or off for every response.
if "REFRESH_COOKIE_SECURE" in os.environ:
    REFRESH_COOKIE_SECURE: Optional[bool] = (
        os.getenv("REFRESH_COOKIE_SECURE", "false").lower() == "true"
    )
else:
    REFRESH_COOKIE_SECURE = None

# Replaying a rotated refresh token whose family still has a live tip within this
# window is treated as a benign lost-response / concurrent-refresh race and is
# re-issued from the live tip. Older replays are treated as reuse/theft and
# revoke that token's family (that device), not the user's other devices.
REFRESH_REUSE_GRACE = timedelta(
    seconds=int(os.getenv("REFRESH_REUSE_GRACE_SECONDS", "120"))
)


class CreateUserBody(BaseModel):
    username: str
    email: EmailStr
    password: str
    display_name: Optional[str] = None


class LoginBody(BaseModel):
    username: str
    password: str


class UpdateProfileBody(BaseModel):
    email: EmailStr
    display_name: Optional[str] = None


class UpdatePreferencesBody(BaseModel):
    accent_color: Optional[str] = None
    theme_mode: Optional[str] = None  # 'light' or 'dark'


class ChangePasswordBody(BaseModel):
    current_password: str
    new_password: str


def _refresh_cookie_secure(request: Request) -> bool:
    """Whether this response should mark the refresh cookie ``Secure``.

    A ``Secure`` cookie handed out over a plaintext connection is never sent
    back, so pinning ``secure=True`` breaks every HTTP deployment: login stores
    a cookie the client can never return, and each ``/api/auth/refresh`` then
    arrives with no cookie at all. Clients see that as a hard logout the moment
    the access token expires. Decide per request instead, unless
    ``REFRESH_COOKIE_SECURE`` pins it.
    """
    if REFRESH_COOKIE_SECURE is not None:
        return REFRESH_COOKIE_SECURE
    if request.url.scheme == "https":
        return True
    # X-Forwarded-Proto is authoritative only with TRUSTED_PROXY_IPS set, in
    # which case it is already folded into request.url.scheme above. Reading it
    # untrusted here can only *add* Secure, so a spoofed header cannot downgrade
    # the cookie — it can only make a client's own cookie unusable.
    forwarded = request.headers.get("x-forwarded-proto", "")
    return forwarded.split(",")[0].strip().lower() == "https"


def _set_refresh_cookie(request: Request, response: Response, token: str) -> None:
    """Set JWT refresh token cookie."""
    response.set_cookie(
        key=REFRESH_COOKIE_NAME,
        value=token,
        max_age=REFRESH_TOKEN_TTL_DAYS * 86400,  # Convert days to seconds
        httponly=True,
        samesite="lax",
        secure=_refresh_cookie_secure(request),
        path="/api",
    )


def _clear_refresh_cookie(request: Request, response: Response) -> None:
    """Clear JWT refresh token cookie."""
    response.set_cookie(
        key=REFRESH_COOKIE_NAME,
        value="",
        max_age=0,
        httponly=True,
        samesite="lax",
        secure=_refresh_cookie_secure(request),
        path="/api",
    )


def _public_user_dict(row: asyncpg.Record) -> dict:
    return {
        "id": row["id"],
        "username": row["username"],
        "email": row["email"],
        "display_name": row["display_name"] or row["username"],
        "is_admin": bool(row.get("is_admin", False)),
        "accent_color": row.get("accent_color") or "#ff006e",
        "theme_mode": row.get("theme_mode") or "dark",
        "created_at": row["created_at"].isoformat() if row["created_at"] else None,
        "last_login": row["last_login_at"].isoformat()
        if row["last_login_at"]
        else None,
    }


def _validate_password(password: str) -> None:
    """Validate password meets minimum requirements."""
    if len(password) < 8:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Password must be at least 8 characters long.",
        )


@router.post("/api/auth/users", status_code=status.HTTP_201_CREATED)
async def create_user(
    request: Request,
    payload: CreateUserBody,
    current_user: asyncpg.Record = Depends(get_current_admin_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    username = payload.username.strip()
    email = payload.email.strip()
    _validate_password(payload.password)

    existing = await db.fetchrow(
        'SELECT 1 FROM "user" WHERE username = $1 OR email = $2', username, email
    )
    if existing:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Username or email already taken.",
        )

    password_hash = hash_password(payload.password)

    user = await db.fetchrow(
        """
        INSERT INTO "user" (username, email, password_hash, display_name, created_at)
        VALUES ($1, $2, $3, $4, NOW())
        RETURNING *
        """,
        username,
        email,
        password_hash,
        payload.display_name.strip() if payload.display_name else None,
    )

    log_security_event(
        "user_created",
        request,
        level=logging.INFO,
        admin_user_id=current_user["id"],
        admin_username=current_user["username"],
        created_user_id=user["id"],
        created_username=user["username"],
    )

    return _public_user_dict(user)


@router.post("/api/auth/login")
@limiter.limit("5/minute")
async def login(
    request: Request,
    payload: LoginBody,
    response: Response,
    db: asyncpg.Connection = Depends(get_db),
):
    """Login with username/password, returns JWT access token and sets refresh cookie."""
    
    username = payload.username.strip()

    # Get user by username or email
    user = await get_user_by_username_or_email(db, username)

    if not user or not verify_password(payload.password, user["password_hash"]):
        log_security_event(
            "login_failed",
            request,
            level=logging.WARNING,
            username=username,
        )
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid credentials."
        )

    if not user.get("is_active", True):
        log_security_event(
            "login_inactive_user",
            request,
            level=logging.WARNING,
            user_id=user["id"],
            username=user["username"],
        )
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN, detail="Account is disabled."
        )

    result = await _start_session(request, response, db, user)

    log_security_event(
        "login_success",
        request,
        level=logging.INFO,
        user_id=user["id"],
        username=user["username"],
    )
    return result


async def _start_session(
    request: Request,
    response: Response,
    db: asyncpg.Connection,
    user: asyncpg.Record,
) -> dict:
    """Sign ``user`` in on this client: a new refresh-token family in the
    cookie, an access token in the body. Shared by password login and
    device-code sign-in so both hand out exactly the same session."""
    now = datetime.now(timezone.utc)
    await db.execute(
        'UPDATE "user" SET last_login_at = $1 WHERE id = $2', now, user["id"]
    )

    access_token = create_access_token(user_id=user["id"])

    refresh_token = generate_refresh_token()
    await create_refresh_session(
        db=db,
        user_id=user["id"],
        token_hash=hash_refresh_token(refresh_token),
        expires_at=now + timedelta(days=REFRESH_TOKEN_TTL_DAYS),
        user_agent=request.headers.get("user-agent"),
        ip=get_client_ip(request),
    )
    _set_refresh_cookie(request, response, refresh_token)

    user_data = _public_user_dict(user)
    return {
        **user_data,
        "access_token": access_token,
        "token_type": "bearer",
        "user": user_data,
    }


# ----------------------------------------------------------------------------
# Device-code sign-in (TV app)
# ----------------------------------------------------------------------------

DEVICE_CODE_TTL = timedelta(minutes=10)
# Seconds a device waits between polls. Polling faster answers 429 slow_down.
DEVICE_POLL_INTERVAL = 5


class DeviceStartBody(BaseModel):
    client_name: Optional[str] = Field(default=None, max_length=80)


class DevicePollBody(BaseModel):
    device_code: str = Field(min_length=1, max_length=200)


class DeviceDecisionBody(BaseModel):
    user_code: str = Field(min_length=1, max_length=20)


def _same_network(a: Optional[str], b: Optional[str]) -> bool:
    """Whether two client addresses look like one household: the same address
    (one public IP behind NAT) or both private IPv4 in the same /24 (a LAN)."""
    if not a or not b:
        return False
    if a == b:
        return True
    try:
        ia, ib = ipaddress.ip_address(a), ipaddress.ip_address(b)
    except ValueError:
        return False
    if ia.version != 4 or ib.version != 4 or not (ia.is_private and ib.is_private):
        return False
    return ipaddress.ip_network(f"{a}/24", strict=False) == ipaddress.ip_network(f"{b}/24", strict=False)


def _device_code_view(row: asyncpg.Record, request: Request) -> dict:
    """What /activate shows before approving. ``client_name`` is whatever the
    device sent, so the page also says whether the device asked from the same
    network as this browser: a code started elsewhere and sent as a link is how
    device-code phishing works (RFC 8628 §5.4)."""
    return {
        "user_code": format_user_code(row["user_code"]),
        "client_name": row["client_name"],
        "ip": row["ip"],
        "same_network": _same_network(row["ip"], get_client_ip(request)),
        "created_at": row["created_at"].isoformat(),
        "expires_at": row["expires_at"].isoformat(),
    }


@router.post("/api/auth/device/start")
@limiter.limit("10/minute")
async def device_start(
    request: Request,
    payload: DeviceStartBody,
    db: asyncpg.Connection = Depends(get_db),
):
    """Start device-code sign-in for a client with no keyboard (the TV app).

    Returns a secret ``device_code`` for the client to poll with and a short
    ``user_code`` to show the user, who approves it at ``verification_path``
    on this server while signed in. The client then polls
    ``/api/auth/device/poll`` every ``interval`` seconds until ``expires_in``.
    """
    await purge_expired_device_codes(db)
    device_code = secrets.token_urlsafe(32)
    expires_at = datetime.now(timezone.utc) + DEVICE_CODE_TTL
    for _ in range(5):
        user_code = "".join(
            secrets.choice(USER_CODE_ALPHABET) for _ in range(USER_CODE_LENGTH)
        )
        try:
            await create_device_code(
                db,
                device_code_hash=hash_refresh_token(device_code),
                user_code=user_code,
                expires_at=expires_at,
                client_name=(payload.client_name or "").strip() or None,
                ip=get_client_ip(request),
            )
            break
        except asyncpg.UniqueViolationError:
            continue
    else:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Could not allocate a sign-in code. Try again.",
        )

    log_security_event("device_code_issued", request, level=logging.INFO)
    return {
        "device_code": device_code,
        "user_code": format_user_code(user_code),
        "verification_path": "/activate",
        "expires_in": int(DEVICE_CODE_TTL.total_seconds()),
        "interval": DEVICE_POLL_INTERVAL,
    }


@router.post("/api/auth/device/poll")
@limiter.limit("30/minute")
async def device_poll(
    request: Request,
    payload: DevicePollBody,
    response: Response,
    db: asyncpg.Connection = Depends(get_db),
):
    """Exchange an approved device code for a session.

    202 ``authorization_pending`` until a user approves the code; then 200
    with the same body as ``/api/auth/login`` (and the refresh cookie), once.
    429 ``slow_down`` when polled faster than ``interval``; 403
    ``access_denied`` when the user refused; 410 ``expired_token`` when the
    code is unknown, expired or already used.
    """
    row = await get_device_code_by_hash(db, hash_refresh_token(payload.device_code))
    now = datetime.now(timezone.utc)
    if row is None or row["consumed_at"] is not None or row["expires_at"] <= now:
        raise HTTPException(status_code=status.HTTP_410_GONE, detail="expired_token")
    if row["denied_at"] is not None:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="access_denied")

    last_polled = row["last_polled_at"]
    await db.execute(
        "UPDATE auth_device_code SET last_polled_at = $1 WHERE id = $2", now, row["id"]
    )

    if row["approved_at"] is None:
        # One second of slack for clock and network jitter.
        if last_polled is not None and now - last_polled < timedelta(
            seconds=DEVICE_POLL_INTERVAL - 1
        ):
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="slow_down"
            )
        response.status_code = status.HTTP_202_ACCEPTED
        return {"status": "authorization_pending"}

    # Consume atomically: two racing polls must not both get a session.
    user_id = await db.fetchval(
        """
        UPDATE auth_device_code SET consumed_at = NOW()
        WHERE id = $1 AND consumed_at IS NULL
        RETURNING approved_user_id
        """,
        row["id"],
    )
    if user_id is None:
        raise HTTPException(status_code=status.HTTP_410_GONE, detail="expired_token")

    user = await get_user_by_id(db, user_id)
    if user is None or not user.get("is_active", True):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="access_denied")

    result = await _start_session(request, response, db, user)
    log_security_event(
        "device_login_success",
        request,
        level=logging.INFO,
        user_id=user["id"],
        username=user["username"],
        client_name=row["client_name"],
    )
    return result


@router.get("/api/auth/device")
@limiter.limit("20/minute")
async def device_lookup(
    request: Request,
    user_code: str,
    current_user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    """Describe a pending device code (client name, address, age) so the user
    can check it is their device before approving it on /activate."""
    row = await get_pending_device_code(db, normalize_user_code(user_code))
    if row is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="That code is wrong or has expired.",
        )
    return _device_code_view(row, request)


async def _decide_device_code(
    request: Request,
    db: asyncpg.Connection,
    user: asyncpg.Record,
    user_code: str,
    approve: bool,
) -> dict:
    code = normalize_user_code(user_code)
    if approve:
        row = await db.fetchrow(
            """
            UPDATE auth_device_code
            SET approved_user_id = $1, approved_at = NOW()
            WHERE user_code = $2 AND expires_at > NOW()
              AND approved_at IS NULL AND denied_at IS NULL AND consumed_at IS NULL
            RETURNING *
            """,
            user["id"],
            code,
        )
    else:
        row = await db.fetchrow(
            """
            UPDATE auth_device_code SET denied_at = NOW()
            WHERE user_code = $1 AND expires_at > NOW()
              AND approved_at IS NULL AND denied_at IS NULL AND consumed_at IS NULL
            RETURNING *
            """,
            code,
        )
    if row is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="That code is wrong or has expired.",
        )
    log_security_event(
        "device_code_approved" if approve else "device_code_denied",
        request,
        level=logging.INFO,
        user_id=user["id"],
        username=user["username"],
        client_name=row["client_name"],
    )
    return _device_code_view(row, request)


@router.post("/api/auth/device/approve")
@limiter.limit("10/minute")
async def device_approve(
    request: Request,
    payload: DeviceDecisionBody,
    current_user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    """Approve a device code: that device signs in as the current user."""
    return await _decide_device_code(request, db, current_user, payload.user_code, True)


@router.post("/api/auth/device/deny")
@limiter.limit("10/minute")
async def device_deny(
    request: Request,
    payload: DeviceDecisionBody,
    current_user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    """Refuse a device code: the device's next poll gets 403 access_denied."""
    return await _decide_device_code(request, db, current_user, payload.user_code, False)


@router.post("/api/auth/logout")
async def logout(
    request: Request, response: Response, db: asyncpg.Connection = Depends(get_db)
):
    """Logout by revoking refresh session and clearing cookie."""
    refresh_token = request.cookies.get(REFRESH_COOKIE_NAME)
    if refresh_token:
        token_hash = hash_refresh_token(refresh_token)
        await revoke_refresh_session(db, token_hash)
        log_security_event("logout", request, level=logging.INFO)
    
    _clear_refresh_cookie(request, response)
    return {"ok": True}


@router.post("/api/auth/refresh")
@limiter.limit("10/minute")
async def refresh(
    request: Request, response: Response, db: asyncpg.Connection = Depends(get_db)
):
    """Refresh access token using refresh token cookie (with rotation)."""
    refresh_token = request.cookies.get(REFRESH_COOKIE_NAME)
    
    if not refresh_token:
        log_security_event("refresh_missing", request, level=logging.INFO)
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing refresh token",
        )
    
    # Lookup refresh session (including revoked/expired, for reuse detection)
    token_hash = hash_refresh_token(refresh_token)
    session = await get_refresh_session_state(db, token_hash)

    if not session:
        log_security_event("refresh_invalid", request, level=logging.WARNING)
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired refresh token",
        )

    user_id = session["user_id"]
    family_id = session["family_id"]
    now = datetime.now(timezone.utc)

    if not session.get("is_active", True):
        log_security_event(
            "refresh_inactive_user",
            request,
            level=logging.WARNING,
            user_id=user_id,
        )
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired refresh token",
        )

    if session["expires_at"] <= now:
        log_security_event("refresh_expired", request, level=logging.INFO)
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired refresh token",
        )

    # Decide which token to rotate. Normally the presented token is the live tip
    # of its family and we rotate it directly. If it was already rotated away, a
    # replay landed here — recover the benign cases and punish only real reuse.
    rotate_from = session

    if session["revoked_at"] is not None:
        # The presented token was already rotated. If the family still has a live
        # tip and the rotation was recent, this is a benign lost-response /
        # concurrent-refresh: the client simply never saw the new cookie. Re-issue
        # from the live tip instead of logging them out.
        tip = await get_live_session_for_family(db, family_id)
        if tip is not None and (now - session["revoked_at"]) <= REFRESH_REUSE_GRACE:
            log_security_event(
                "refresh_recovered",
                request,
                level=logging.INFO,
                user_id=user_id,
            )
            rotate_from = tip
        elif tip is not None:
            # A stale token replayed while the family is still active: treat as
            # reuse/theft and revoke ONLY this family (this device), leaving the
            # user's other devices signed in.
            await revoke_family(db, family_id)
            log_security_event(
                "refresh_reuse_detected",
                request,
                level=logging.WARNING,
                user_id=user_id,
                username=session["username"],
            )
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or expired refresh token",
            )
        else:
            # Family already fully revoked/expired (e.g. prior logout or theft
            # response). Nothing to recover — just reject.
            log_security_event(
                "refresh_stale", request, level=logging.INFO, user_id=user_id
            )
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or expired refresh token",
            )

    # Rotate within the family: revoke the current live token, issue a successor.
    await revoke_refresh_session(db, rotate_from["token_hash"])

    new_refresh_token = generate_refresh_token()
    new_token_hash = hash_refresh_token(new_refresh_token)
    expires_at = now + timedelta(days=REFRESH_TOKEN_TTL_DAYS)

    await create_refresh_session(
        db=db,
        user_id=user_id,
        token_hash=new_token_hash,
        expires_at=expires_at,
        user_agent=request.headers.get("user-agent"),
        ip=get_client_ip(request),
        family_id=family_id,
    )

    # Set new refresh cookie
    _set_refresh_cookie(request, response, new_refresh_token)

    # Create new access token
    access_token = create_access_token(user_id=user_id)

    return {
        "access_token": access_token,
        "token_type": "bearer",
    }


@router.post("/api/auth/logout-all")
async def logout_all(
    user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    """Logout from all devices by revoking all refresh sessions."""
    # Count sessions before revoking
    count = await db.fetchval(
        "SELECT COUNT(*) FROM auth_refresh_session WHERE user_id = $1 AND revoked_at IS NULL",
        user["id"],
    )
    
    # Revoke all sessions
    await revoke_all_user_sessions(db, user["id"])
    
    return {
        "ok": True,
        "sessions_revoked": count,
    }


@router.get("/api/auth/me")
async def me(
    user: asyncpg.Record = Depends(get_current_user_jwt),
):
    """Get current user profile using JWT authentication."""
    return _public_user_dict(user)


@router.put("/api/auth/profile")
async def update_profile(
    payload: UpdateProfileBody,
    user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    email = payload.email.strip()
    display_name = (
        payload.display_name.strip() if payload.display_name else user["display_name"]
    )

    existing = await db.fetchrow(
        'SELECT 1 FROM "user" WHERE email = $1 AND id != $2',
        email,
        user["id"],
    )
    if existing:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Email already in use.",
        )

    await db.execute(
        'UPDATE "user" SET email = $1, display_name = $2 WHERE id = $3',
        email,
        display_name,
        user["id"],
    )
    updated_user = await db.fetchrow(
        'SELECT * FROM "user" WHERE id = $1',
        user["id"],
    )
    return _public_user_dict(updated_user or user)


@router.post("/api/auth/password")
async def change_password(
    payload: ChangePasswordBody,
    request: Request,
    response: Response,
    user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    _validate_password(payload.new_password)

    if not verify_password(payload.current_password, user["password_hash"]):
        log_security_event(
            "password_change_failed",
            request,
            level=logging.WARNING,
            user_id=user["id"],
            username=user["username"],
        )
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Current password is incorrect.",
        )

    new_hash = hash_password(payload.new_password)
    await db.execute(
        'UPDATE "user" SET password_hash = $1 WHERE id = $2',
        new_hash,
        user["id"],
    )
    # Invalidate other sessions but keep current one
    await db.execute(
        "DELETE FROM auth_refresh_session WHERE user_id = $1 AND revoked_at IS NULL",
        user["id"],
    )
    _clear_refresh_cookie(request, response)
    log_security_event(
        "password_changed",
        request,
        level=logging.INFO,
        user_id=user["id"],
        username=user["username"],
    )
    return {"ok": True}


@router.patch("/api/auth/preferences")
async def update_preferences(
    payload: UpdatePreferencesBody,
    user: asyncpg.Record = Depends(get_current_user_jwt),
    db: asyncpg.Connection = Depends(get_db),
):
    """Update user preferences (accent color, theme mode)"""
    
    updates = []
    values = []
    
    # Validate accent color if provided
    if payload.accent_color:
        import re
        if not re.match(r'^#[0-9A-Fa-f]{6}$', payload.accent_color):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid color format. Must be hex color like #ff006e",
            )
        updates.append(f"accent_color = ${len(values) + 1}")
        values.append(payload.accent_color)
        
    if payload.theme_mode:
        if payload.theme_mode not in ['dark', 'light']:
             raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid theme mode. Must be 'dark' or 'light'",
            )
        updates.append(f"theme_mode = ${len(values) + 1}")
        values.append(payload.theme_mode)

    if updates:
        values.append(user["id"])
        await db.execute(
            f'UPDATE "user" SET {", ".join(updates)} WHERE id = ${len(values)}',
            *values
        )
    updated_user = await db.fetchrow(
        'SELECT * FROM "user" WHERE id = $1',
        user["id"],
    )
    return _public_user_dict(updated_user or user)


class SetupBody(BaseModel):
    username: str
    email: EmailStr
    password: str
    display_name: Optional[str] = None


@router.get("/api/auth/setup-status")
async def setup_status(db: asyncpg.Connection = Depends(get_db)):
    count = await db.fetchval('SELECT COUNT(*) FROM "user"')
    return {"setup_required": count == 0}


@router.post("/api/auth/setup", status_code=status.HTTP_201_CREATED)
async def setup_first_user(
    request: Request,
    response: Response,
    payload: SetupBody,
    db: asyncpg.Connection = Depends(get_db),
):
    _validate_password(payload.password)

    username = payload.username.strip()
    email = payload.email.strip()
    password_hash = hash_password(payload.password)
    display_name = payload.display_name.strip() if payload.display_name else None

    async with db.transaction():
        # Serialize concurrent setup attempts within the same transaction
        await db.execute("SELECT pg_advisory_xact_lock(997342)")

        user = await db.fetchrow(
            """
            INSERT INTO "user" (username, email, password_hash, display_name, is_admin, created_at)
            SELECT $1, $2, $3, $4, TRUE, NOW()
            WHERE NOT EXISTS (SELECT 1 FROM "user")
            RETURNING *
            """,
            username,
            email,
            password_hash,
            display_name,
        )

        if user is None:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Setup has already been completed. A user already exists.",
            )

        access_token = create_access_token(user_id=user["id"])

        refresh_token = generate_refresh_token()
        refresh_token_hash = hash_refresh_token(refresh_token)
        expires_at = datetime.now(timezone.utc) + timedelta(days=REFRESH_TOKEN_TTL_DAYS)

        await create_refresh_session(
            db=db,
            user_id=user["id"],
            token_hash=refresh_token_hash,
            expires_at=expires_at,
            user_agent=request.headers.get("user-agent"),
            ip=get_client_ip(request),
        )

    log_security_event(
        "setup_completed",
        request,
        level=logging.INFO,
        user_id=user["id"],
        username=user["username"],
    )

    _set_refresh_cookie(request, response, refresh_token)

    user_data = _public_user_dict(user)
    return {
        "access_token": access_token,
        "token_type": "bearer",
        "user": user_data,
    }
