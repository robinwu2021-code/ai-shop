-- Apply to the existing MySQL 9 n_secret schema after running embedded-secret-preflight.sql.
-- The shared schema keeps its own Flyway history. Use the dedicated Shop data source with private Flyway disabled.
-- One atomic ALTER preserves the IDs, encrypted material, metadata, and secret_hash of existing versions.
-- If the four columns and both unique indexes are already installed, skip this statement.
ALTER TABLE sec_key_version
  ADD COLUMN material_digest CHAR(64) NULL COMMENT 'Shop DIGEST: SHA-256 of the presented credential',
  ADD COLUMN credential_key VARCHAR(120) NULL COMMENT 'Shop DIGEST: namespace|owner_type|external_key_id',
  ADD COLUMN label VARCHAR(80) NULL COMMENT 'Shop DIGEST: display label',
  ADD COLUMN scope VARCHAR(255) NULL COMMENT 'Shop DIGEST: caller-defined permission scope',
  ADD UNIQUE KEY uk_sec_key_version_3 (material_digest),
  ADD UNIQUE KEY uk_sec_key_version_4 (credential_key),
  ADD CONSTRAINT ck_shop_sec_key_version_digest CHECK (
    storage_tier <> 'DIGEST' OR (material_digest IS NOT NULL AND credential_key IS NOT NULL
      AND sec_secret_blob_id IS NULL AND public_material IS NULL)
  );
