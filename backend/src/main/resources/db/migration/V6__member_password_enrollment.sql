ALTER TABLE member_portal_accounts ADD COLUMN password_hash VARCHAR(72);
ALTER TABLE member_portal_accounts ADD COLUMN enrollment_proof_hash VARCHAR(64);
ALTER TABLE member_portal_accounts ADD COLUMN recovery_token_hash VARCHAR(64);
ALTER TABLE member_portal_accounts ADD COLUMN recovery_expires_at TIMESTAMP(6) WITH TIME ZONE;
ALTER TABLE member_portal_accounts ADD COLUMN session_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE member_portal_accounts ADD CONSTRAINT member_recovery_consistent
    CHECK ((recovery_token_hash IS NULL) = (recovery_expires_at IS NULL));
CREATE UNIQUE INDEX member_recovery_scoped_token ON member_portal_accounts(gym_id, recovery_token_hash)
    WHERE recovery_token_hash IS NOT NULL;
