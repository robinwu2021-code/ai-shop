-- Run before and after embedded-secret-digest-compat.sql on the existing MySQL 9 n_secret schema.
-- Report only shape and counts. For cutover, require zero legacy hashes, broken links, and envelope failures.
-- Take the pre/post comparison while writers are quiesced so that the original counts remain comparable.
START TRANSACTION READ ONLY;

SELECT DATABASE() AS schema_name, VERSION() AS server_version;

SELECT column_name, column_type, is_nullable
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'sec_key_version'
  AND column_name IN ('secret_hash', 'material_digest', 'credential_key', 'label', 'scope')
ORDER BY column_name;

SELECT index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS columns_in_key
FROM information_schema.statistics
WHERE table_schema = DATABASE() AND table_name = 'sec_key_version' AND non_unique = 0
GROUP BY index_name ORDER BY index_name;

SELECT COUNT(*) AS existing_versions,
       COUNT(CASE WHEN v.secret_hash IS NOT NULL THEN 1 END) AS legacy_hashes,
       COUNT(CASE WHEN k.id IS NULL OR (v.storage_tier IN ('L2', 'L3') AND (
         b.id IS NULL OR b.owner_type IS NULL OR b.owner_type <> 'KEY_VERSION'
         OR NOT (b.owner_id <=> v.id) OR NOT (b.namespace <=> k.namespace) OR NOT (b.env <=> k.env)
       )) THEN 1 END) AS broken_version_links
FROM sec_key_version v
LEFT JOIN sec_key k ON k.id = v.sec_key_id
LEFT JOIN sec_secret_blob b ON b.id = v.sec_secret_blob_id;

SELECT COUNT(*) AS existing_envelopes,
       COUNT(CASE WHEN m.id IS NULL
         OR NOT (m.namespace <=> b.namespace) OR NOT (m.env <=> b.env)
         OR NOT (b.algorithm <=> 'AES-256-GCM')
         OR SHA2(CONCAT(b.id, '|', b.namespace, '|', b.owner_type, '|', b.owner_id, '|', b.env), 256) IS NULL
         OR NOT (BINARY b.aad_sha256 <=> BINARY SHA2(
              CONCAT(b.id, '|', b.namespace, '|', b.owner_type, '|', b.owner_id, '|', b.env), 256))
         OR NOT (OCTET_LENGTH(FROM_BASE64(b.data_key_cipher)) <=> 60)
         OR COALESCE(OCTET_LENGTH(FROM_BASE64(b.cipher_text)), 0) < 28
       THEN 1 END) AS invalid_envelope_shape
FROM sec_secret_blob b
LEFT JOIN sec_master_key m ON m.id = b.sec_master_key_id;

ROLLBACK;
