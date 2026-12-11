-- liquibase formatted sql

-- changeset kyrsach4:001-accounts
CREATE TABLE users (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE,
    password_hash varchar(60) NOT NULL,
    display_name varchar(120) NOT NULL,
    created_at timestamptz NOT NULL,
    CHECK (email = lower(email)),
    CHECK (length(trim(display_name)) > 0)
);
CREATE TABLE roles (
    code varchar(32) PRIMARY KEY
);
INSERT INTO roles (code) VALUES ('USER'), ('ADMIN');
CREATE TABLE user_roles (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_code varchar(32) NOT NULL REFERENCES roles(code),
    PRIMARY KEY (user_id, role_code)
);
CREATE TABLE refresh_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > created_at)
);
CREATE INDEX ix_refresh_sessions_user ON refresh_sessions (user_id);
CREATE TABLE consents (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    purpose varchar(32) NOT NULL CHECK (purpose IN ('EXTERNAL_DATA_IMPORT', 'DATA_ANALYSIS')),
    granted boolean NOT NULL,
    policy_version varchar(16) NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (user_id, purpose)
);
CREATE TABLE audit_events (
    id uuid PRIMARY KEY,
    actor_id uuid REFERENCES users(id) ON DELETE SET NULL,
    action varchar(32) NOT NULL,
    purpose varchar(32),
    created_at timestamptz NOT NULL
);
CREATE INDEX ix_audit_events_created ON audit_events (created_at DESC, id DESC);
