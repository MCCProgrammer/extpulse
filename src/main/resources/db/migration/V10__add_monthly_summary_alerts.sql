-- MONTHLY_SUMMARY: on the 1st, the month before's gains, best day and new reviews.
ALTER TABLE alert_rules DROP CONSTRAINT alert_rules_type_check;
ALTER TABLE alert_rules ADD CONSTRAINT alert_rules_type_check
    CHECK (type IN ('LOW_RATING', 'INSTALL_SPIKE', 'NEW_VERSION', 'COLLECTION_FAILING', 'WEEKLY_SUMMARY',
                    'MILESTONE', 'MONTHLY_SUMMARY'));
