-- Apply once to an existing database before backfilling encrypted fields.

ALTER TABLE guest ADD COLUMN name_encrypted VARCHAR(1024);
ALTER TABLE guest ADD COLUMN name_lookup BINARY(32);
ALTER TABLE guest ADD COLUMN identity_number_encrypted VARCHAR(1024);
ALTER TABLE guest ADD COLUMN identity_number_lookup BINARY(32);
ALTER TABLE guest ADD COLUMN phone_encrypted VARCHAR(1024);
ALTER TABLE guest ADD COLUMN phone_lookup BINARY(32);
ALTER TABLE guest ADD COLUMN email_encrypted VARCHAR(1024);
ALTER TABLE guest ADD COLUMN email_lookup BINARY(32);
ALTER TABLE guest ADD COLUMN pii_key_version VARCHAR(32);

ALTER TABLE member ADD COLUMN email_encrypted VARCHAR(1024);
ALTER TABLE member ADD COLUMN email_lookup BINARY(32) UNIQUE;
ALTER TABLE member ADD COLUMN pii_key_version VARCHAR(32);

ALTER TABLE booking ADD COLUMN booking_number_encrypted VARCHAR(1024);
ALTER TABLE booking ADD COLUMN booking_number_lookup BINARY(32) UNIQUE;
ALTER TABLE booking ADD COLUMN pii_key_version VARCHAR(32);

ALTER TABLE account ADD COLUMN email_encrypted VARCHAR(1024);
ALTER TABLE account ADD COLUMN email_lookup BINARY(32) UNIQUE;
ALTER TABLE account ADD COLUMN pii_key_version VARCHAR(32);

-- Exact-match indexes for encrypted guest fields.
CREATE INDEX idx_guest_name_lookup ON guest (name_lookup);
CREATE INDEX idx_guest_identity_number_lookup ON guest (identity_number_lookup);
CREATE INDEX idx_guest_phone_lookup ON guest (phone_lookup);
CREATE INDEX idx_guest_email_lookup ON guest (email_lookup);
