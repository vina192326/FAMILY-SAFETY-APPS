-- Retire the legacy Owner password hashes that were committed in the original seed migration.
-- A deployment must provision fresh BCrypt hashes through OWNER_PASSWORD_HASHES.
UPDATE owner_passwords
SET active = FALSE, retired_at = COALESCE(retired_at, now())
WHERE active = TRUE
  AND password_hash IN (
    '$2a$12$GC7Xs8naoIn44rdLZXQwNe7u8FVbSBYVFTvlJxCvuYB/n4J1izFb6',
    '$2a$12$oPk7qMroEqX7PpLFmgkyHuPhxG7mtcQfKk8GIVBRSJFH/o4UYjS6i',
    '$2a$12$dCQt0mTBKmJ6yQ3X2WzpC.PqKPs9seD9Q8znpyisOH9sg6InzImV2'
  );

-- Any sessions associated with the legacy credentials must not survive this rotation.
UPDATE owner_sessions
SET revoked_at = COALESCE(revoked_at, now())
WHERE revoked_at IS NULL;
