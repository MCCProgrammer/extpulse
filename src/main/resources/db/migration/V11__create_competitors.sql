-- Other publishers' extensions a user compares one of theirs with. A competitor is one
-- listing on one store, compared with the user's own listing on the same store. They
-- live apart from listings: alerts, the public page and badges never see them, and two
-- users can follow the same competitor.
CREATE TABLE competitors (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- The user's extension it competes with.
    extension_id bigint      NOT NULL REFERENCES extensions (id) ON DELETE CASCADE,
    store        text        NOT NULL CHECK (store IN ('VS_MARKETPLACE', 'OPEN_VSX', 'CHROME_WEB_STORE')),
    external_id  text        NOT NULL,
    display_name text        NOT NULL,
    publisher    text,
    url          text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (extension_id, store, external_id)
);

-- What the store showed for a competitor on one day, like snapshots for listings.
CREATE TABLE competitor_snapshots (
    competitor_id bigint        NOT NULL REFERENCES competitors (id) ON DELETE CASCADE,
    taken_on      date          NOT NULL,
    installs      bigint        NOT NULL CHECK (installs >= 0),
    rating_avg    numeric(3, 2) CHECK (rating_avg BETWEEN 0 AND 5),
    rating_count  integer       NOT NULL DEFAULT 0 CHECK (rating_count >= 0),
    version       text,
    collected_at  timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (competitor_id, taken_on)
);
