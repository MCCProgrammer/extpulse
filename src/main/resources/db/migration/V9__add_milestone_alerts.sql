-- MILESTONE: an extension passes a round number of installs across its stores (every
-- 100 up to 1,000, every 1,000 up to 100,000, then every 10,000).
ALTER TABLE alert_rules DROP CONSTRAINT alert_rules_type_check;
ALTER TABLE alert_rules ADD CONSTRAINT alert_rules_type_check
    CHECK (type IN ('LOW_RATING', 'INSTALL_SPIKE', 'NEW_VERSION', 'COLLECTION_FAILING', 'WEEKLY_SUMMARY',
                    'MILESTONE'));
