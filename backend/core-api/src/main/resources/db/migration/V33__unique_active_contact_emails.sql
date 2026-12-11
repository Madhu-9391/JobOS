-- One active contact per user/email, regardless of case or surrounding whitespace.
-- Keep all historical rows (and their referral references) by soft-archiving older duplicates.
WITH ranked_contacts AS (
    SELECT
        c.id,
        ROW_NUMBER() OVER (
            PARTITION BY c.user_id, LOWER(BTRIM(c.email))
            ORDER BY
                (SELECT COUNT(*) FROM referral_emails re WHERE re.contact_id = c.id) DESC,
                c.email_verified DESC,
                c.confidence_score DESC NULLS LAST,
                c.updated_at DESC NULLS LAST,
                c.created_at ASC,
                c.id
        ) AS duplicate_rank
    FROM contacts c
    WHERE c.is_active = TRUE
      AND c.email IS NOT NULL
      AND BTRIM(c.email) <> ''
)
UPDATE contacts c
SET is_active = FALSE,
    updated_at = NOW()
FROM ranked_contacts ranked
WHERE ranked.id = c.id
  AND ranked.duplicate_rank > 1;

CREATE UNIQUE INDEX uq_contacts_active_user_email
    ON contacts (user_id, LOWER(BTRIM(email)))
    WHERE is_active = TRUE
      AND email IS NOT NULL
      AND BTRIM(email) <> '';
