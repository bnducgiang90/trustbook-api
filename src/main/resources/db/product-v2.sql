-- Product completion, wave 2 (spec P6 part 2, P7 part 2, P8, P9, P15 lockout).
-- Runs after product-v1.sql and catalog-template-tt99.sql. Safe to run again. Run grants.sql afterwards.
BEGIN;

-- P8: profile picture and job title live outside k_users, so the legacy queries do not carry large columns.
CREATE TABLE IF NOT EXISTS portal_v2.user_avatar (
    user_id text PRIMARY KEY,
    content bytea NOT NULL CHECK (octet_length(content) <= 524288),
    content_type text NOT NULL DEFAULT 'image/png' CHECK (content_type = 'image/png'),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS portal_v2.user_profile (
    user_id text PRIMARY KEY,
    title text CHECK (char_length(title) <= 100),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- P8, P15: tokens issued before valid_after are refused. Set on password change and on "log out all devices".
CREATE TABLE IF NOT EXISTS portal_v2.user_session (
    user_id text PRIMARY KEY,
    valid_after timestamptz NOT NULL
);

-- P7: every grant, role change, revocation, transfer of the manager role and departure.
CREATE TABLE IF NOT EXISTS portal_v2.access_log (
    id bigserial PRIMARY KEY,
    mst text NOT NULL,
    actor text NOT NULL,
    target text NOT NULL,
    action text NOT NULL CHECK (action IN ('grant', 'change', 'revoke', 'transfer', 'leave')),
    old_role text,
    new_role text,
    at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS access_log_unit ON portal_v2.access_log (mst, at DESC);

-- P7 transfer of the manager role (and later the staff area): a 6-digit code mailed to the signed-in user.
CREATE TABLE IF NOT EXISTS portal_v2.action_code (
    user_id text NOT NULL,
    purpose text NOT NULL CHECK (purpose IN ('transfer', 'staff')),
    digest text NOT NULL,
    payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    attempts int NOT NULL DEFAULT 0,
    sent_at timestamptz NOT NULL DEFAULT now(),
    expires timestamptz NOT NULL,
    PRIMARY KEY (user_id, purpose)
);

-- P15: failed sign-ins, counted per account and address. Rows older than two days are removed by the mail sender cleanup.
CREATE TABLE IF NOT EXISTS portal_v2.login_failure (
    id bigserial PRIMARY KEY,
    account text NOT NULL,
    ip text NOT NULL,
    at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS login_failure_account ON portal_v2.login_failure (account, at DESC);
CREATE INDEX IF NOT EXISTS login_failure_ip ON portal_v2.login_failure (ip, at DESC);

-- P9: sign in with the email. Only an email used by exactly one account works; the lookup is case insensitive.
CREATE INDEX IF NOT EXISTS k_users_email_lower ON public.k_users (lower(email));

COMMIT;
