-- Apply once to existing databases before deploying the updated application.
-- Historical payments keep NULL because their confirmation time is unknown.
ALTER TABLE payment ADD COLUMN paid_at TIMESTAMP NULL;
