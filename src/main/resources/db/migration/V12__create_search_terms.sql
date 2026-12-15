-- Words a user wants their extension found by on a store's search. Each term is searched
-- every day with the collection, to see where the extension comes up. Only the VS Code
-- stores: the Chrome Web Store's search can't be read.
CREATE TABLE search_terms (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    extension_id bigint      NOT NULL REFERENCES extensions (id) ON DELETE CASCADE,
    store        text        NOT NULL CHECK (store IN ('VS_MARKETPLACE', 'OPEN_VSX')),
    term         text        NOT NULL CHECK (length(term) BETWEEN 1 AND 100),
    created_at   timestamptz NOT NULL DEFAULT now()
);

-- A term once per extension and store, whatever its case: the stores ignore case too.
CREATE UNIQUE INDEX search_terms_term_key ON search_terms (extension_id, store, lower(term));

-- What a search showed on one day.
CREATE TABLE search_ranks (
    search_term_id bigint      NOT NULL REFERENCES search_terms (id) ON DELETE CASCADE,
    taken_on       date        NOT NULL,
    -- Where the extension came, from 1; NULL when it wasn't in the first 100.
    position       integer     CHECK (position >= 1),
    -- How many listings matched, as the store counts them.
    results        bigint      NOT NULL CHECK (results >= 0),
    -- The first 10 results: [{externalId, displayName, publisher, installs}].
    top            jsonb       NOT NULL,
    collected_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (search_term_id, taken_on)
);
