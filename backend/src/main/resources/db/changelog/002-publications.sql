-- liquibase formatted sql

-- changeset kyrsach4:002-publications
CREATE TABLE data_sources (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    identity_key varchar(64) NOT NULL,
    kind varchar(10) NOT NULL CHECK (kind IN ('ARCHIVE', 'EXTERNAL')),
    platform varchar(10) NOT NULL CHECK (platform IN ('archive', 'bluesky', 'mastodon')),
    authority varchar(253) NOT NULL,
    profile_external_id varchar(1024) NOT NULL,
    display_name varchar(120) NOT NULL,
    dataset_kind varchar(10) NOT NULL CHECK (dataset_kind IN ('personal', 'synthetic')),
    handle varchar(253),
    last_synced_at timestamptz,
    partial boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL,
    UNIQUE (user_id, identity_key),
    CHECK ((kind = 'ARCHIVE' AND handle IS NULL AND last_synced_at IS NULL AND NOT partial)
        OR (kind = 'EXTERNAL' AND platform IN ('bluesky', 'mastodon')
            AND dataset_kind = 'personal' AND handle IS NOT NULL AND last_synced_at IS NOT NULL))
);
CREATE INDEX ix_data_sources_owner_created ON data_sources (user_id, created_at DESC, id DESC);

CREATE TABLE publications (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
    external_key varchar(64) NOT NULL,
    external_id varchar(1024) NOT NULL,
    published_at timestamptz NOT NULL,
    content text NOT NULL CHECK (char_length(content) <= 50000),
    language varchar(35),
    hashtags_known boolean NOT NULL,
    metrics_observed_at timestamptz,
    likes bigint CHECK (likes BETWEEN 0 AND 9007199254740991),
    replies bigint CHECK (replies BETWEEN 0 AND 9007199254740991),
    reposts bigint CHECK (reposts BETWEEN 0 AND 9007199254740991),
    fingerprint varchar(64) NOT NULL,
    UNIQUE (source_id, external_key),
    CHECK (metrics_observed_at IS NULL OR metrics_observed_at >= published_at),
    CHECK (metrics_observed_at IS NOT NULL OR (likes IS NULL AND replies IS NULL AND reposts IS NULL))
);
CREATE INDEX ix_publications_source_date ON publications (source_id, published_at DESC, id DESC);

CREATE TABLE publication_hashtags (
    publication_id uuid NOT NULL REFERENCES publications(id) ON DELETE CASCADE,
    tag varchar(100) NOT NULL,
    PRIMARY KEY (publication_id, tag)
);
