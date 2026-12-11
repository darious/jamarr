-- Device-code sign-in for the TV app. The TV shows a short user code; a
-- signed-in user approves it on /activate; the TV's poll then receives a
-- normal refresh session. Only the SHA-256 of the device code is stored.
CREATE TABLE IF NOT EXISTS auth_device_code (
    id BIGSERIAL PRIMARY KEY,
    device_code_hash TEXT UNIQUE NOT NULL,
    user_code TEXT UNIQUE NOT NULL,
    client_name TEXT,
    ip TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    last_polled_at TIMESTAMPTZ,
    approved_user_id BIGINT REFERENCES "user"(id) ON DELETE CASCADE,
    approved_at TIMESTAMPTZ,
    denied_at TIMESTAMPTZ,
    consumed_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_auth_device_code_expires_at
    ON auth_device_code(expires_at);
