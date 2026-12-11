ALTER TABLE referral_emails DROP CONSTRAINT chk_referral_emails_status;
ALTER TABLE referral_emails ADD CONSTRAINT chk_referral_emails_status
    CHECK (status IN ('DRAFT','SENT','DELIVERED','OPENED','REPLIED','FAILED','SEND_UNCONFIRMED'));
