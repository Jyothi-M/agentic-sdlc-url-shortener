-- Maps a short code to its destination URL.
CREATE TABLE url_mapping (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Generated codes are 7-char base62; column is wider so custom aliases can be added later
    -- without a type change. Case-sensitive (Postgres default collation compare is case-sensitive).
    short_code  VARCHAR(32)   NOT NULL,
    long_url    TEXT          NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- Reserved for link expiry (not implemented yet). Always NULL for now; NULL = never expires.
    expires_at  TIMESTAMPTZ   NULL,

    -- Source of truth for uniqueness; the app retries generation on violation. Also serves as
    -- the lookup index for redirects.
    CONSTRAINT uq_url_mapping_short_code UNIQUE (short_code),
    CONSTRAINT ck_url_mapping_long_url_length CHECK (char_length(long_url) <= 2048)
);
