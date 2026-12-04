-- One row per redirect. Append-only.
CREATE TABLE click_event (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    url_mapping_id  BIGINT        NOT NULL
                    REFERENCES url_mapping (id) ON DELETE CASCADE,
    clicked_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- HMAC-SHA256(client_ip, server secret) as 64 lowercase hex chars. The raw IP is NEVER stored.
    -- Nullable in case the client IP cannot be determined.
    ip_hash         CHAR(64)      NULL,
    user_agent      VARCHAR(512)  NULL,   -- truncated by the app if longer
    referrer        VARCHAR(2048) NULL,   -- truncated by the app if longer

    CONSTRAINT ck_click_event_ip_hash_format CHECK (ip_hash IS NULL OR ip_hash ~ '^[0-9a-f]{64}$')
);

-- Supports stats queries: total / unique / per-day clicks for one link, filtered by time.
CREATE INDEX ix_click_event_url_mapping_id_clicked_at
    ON click_event (url_mapping_id, clicked_at);
