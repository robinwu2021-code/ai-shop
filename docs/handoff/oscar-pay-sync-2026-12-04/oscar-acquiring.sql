-- oscar@umeshop.ai 支付聯調：直接寫 166 收單庫 n_pay_acquiring（草稿，未執行，待用戶批准）。
-- 繞開運營端（2026-12-04 用戶決定）。欄位取值依 near-pay d9040aac 下單鏈路（InternalOrderOwnership、
-- ChannelAccountStore、LinePayProductPlanner），來源參數照 81：source_system=AI_SHOP、source_scope=MAIN、
-- tenant=MAIN、market=TW、funds_path=DIRECT。
-- 冪等：所有編號固定，靠各表唯一鍵 INSERT IGNORE，重跑不會多出行。
-- 門店 source_revision=0、profile_hash=NULL：以後 81 正常同步時修訂號更大，會直接覆蓋，不衝突。
-- 執行前：mysqldump n_pay_acquiring 全庫備份。回滾：見文末。
SET NAMES utf8mb4;
START TRANSACTION;

-- 1) 平台商戶（主體 → 商戶）。舊庫 PM2026111707510001 / PM0E0F6CC8F7454D75 只作對照，不沿用。
INSERT IGNORE INTO mer_platform_merchant (tenant_no, merchant_no, display_name, legal_name, legal_form, market, status)
VALUES ('MAIN', 'PM2026120412000001', '李昱達', NULL, NULL, 'TW', 'ACTIVE'),
       ('MAIN', 'PM2026120412000002', '創科系統有限公司', '創科系統有限公司', 'ENTERPRISE', 'TW', 'ACTIVE');

-- 2) 來源映射：下單要求 VERIFIED（舊庫兩戶本來就是 VERIFIED）。
INSERT IGNORE INTO mer_source_link (tenant_no, link_no, merchant_no, source_system, source_scope, external_entity_id,
                                    source_revision, verify_status, verify_reason, claim_status)
VALUES ('MAIN', 'SLOSCAR0000000001', 'PM2026120412000001', 'AI_SHOP', 'MAIN', 'MUME88600253990002308', 0, 'VERIFIED',
        '直接寫庫：oscar 首批支付聯調（2026-12-04），舊庫 SL96B723279D5F4F42 已 VERIFIED', 'ACTIVE'),
       ('MAIN', 'SLOSCAR0000000002', 'PM2026120412000002', 'AI_SHOP', 'MAIN', 'MUME02380159443150569472', 0, 'VERIFIED',
        '直接寫庫：oscar 首批支付聯調（2026-12-04），舊庫 SL167AEDA04EEE4BC3 已 VERIFIED', 'ACTIVE');

-- 3) 門店投影：external_store_id = ai-shop mch_store.id；funds_path_hint 必須 DIRECT（凍結成訂單資金路徑）。
INSERT IGNORE INTO mer_store (tenant_no, store_no, source_system, source_scope, external_store_id, source_revision,
                              name, market, source_status, source_entity_ref, funds_path_hint)
VALUES ('MAIN', 'ST2611210W463ZZ12A',        'AI_SHOP', 'MAIN', '2076', 0, 'Oscar Retail QA 1121', 'TW', 'ACTIVE', 'MUME88600253990002308',    'DIRECT'),
       ('MAIN', 'STUME12517541085359112192', 'AI_SHOP', 'MAIN', '1243', 0, 'ume早餐店',            'TW', 'ACTIVE', 'MUME88600253990002308',    'DIRECT'),
       ('MAIN', 'STUME12811472160039108608', 'AI_SHOP', 'MAIN', '1560', 0, 'ume咖啡廳',            'TW', 'ACTIVE', 'MUME88600253990002308',    'DIRECT'),
       ('MAIN', 'ST2611247EB2YDAA8E',        'AI_SHOP', 'MAIN', '2077', 0, 'Oscar Beauty QA 1124', 'TW', 'ACTIVE', 'MUME02380159443150569472', 'DIRECT');

-- 4) 門店歸屬（當前行 valid_to IS NULL，一店一條）。
INSERT IGNORE INTO mer_store_association (tenant_no, association_no, store_no, merchant_no, origin, valid_from)
VALUES ('MAIN', 'SAOSCAR0000000001', 'ST2611210W463ZZ12A',        'PM2026120412000001', 'SOURCE_LINK', NOW(3)),
       ('MAIN', 'SAOSCAR0000000002', 'STUME12517541085359112192', 'PM2026120412000001', 'SOURCE_LINK', NOW(3)),
       ('MAIN', 'SAOSCAR0000000003', 'STUME12811472160039108608', 'PM2026120412000001', 'SOURCE_LINK', NOW(3)),
       ('MAIN', 'SAOSCAR0000000004', 'ST2611247EB2YDAA8E',        'PM2026120412000002', 'SOURCE_LINK', NOW(3));

-- 5) 商戶成員：oscar 為兩個商戶的管理員（B App 看收款資料用；下單不讀）。
INSERT IGNORE INTO mer_membership (tenant_no, membership_no, merchant_no, source_system, subject_type, subject_id,
                                   role, store_scope, status, granted_by)
VALUES ('MAIN', 'MBOSCAR0000000001', 'PM2026120412000001', 'AI_SHOP', 'USER', 'UUMEU518897318557253632',
        'MERCHANT_ADMIN', 'ALL', 'ACTIVE', 'SQL:oscar-pay-sync-20261204'),
       ('MAIN', 'MBOSCAR0000000002', 'PM2026120412000002', 'AI_SHOP', 'USER', 'UUMEU518897318557253632',
        'MERCHANT_ADMIN', 'ALL', 'ACTIVE', 'SQL:oscar-pay-sync-20261204');

-- 6) 渠道帳戶：照舊庫 pay_merchant id 6（LINEPAY_TEST，mid 1581000931，MERCHANT_OWN/DIRECT/TW/TWD）。
--    新庫用 channel_code=LINEPAY + test_mode=1；憑據走 ENV（credential_ref 可空，按帳戶 id 找 ENV 綁定）。
INSERT IGNORE INTO mer_channel_account (tenant_no, account_no, owner_type, merchant_no, channel_code, mid, sub_mid,
                                        open_mode, funds_path, market, currency, test_mode, source, source_ref,
                                        verify_status, status, registered_by, verified_by, enabled_by)
VALUES ('MAIN', 'PMOSCARLINESB0001', 'MERCHANT', 'PM2026120412000001', 'LINEPAY', '1581000931', '',
        'MERCHANT_OWN', 'DIRECT', 'TW', 'TWD', 1, 'MANUAL', 'legacy:n_pay_merchant.pay_merchant:6',
        'VERIFIED', 'ACTIVE', 'SQL:oscar-pay-sync-20261204', 'SQL:oscar-pay-sync-20261204', 'SQL:oscar-pay-sync-20261204');

-- 7) 帳戶產品：目錄裡 LINE Pay 線上產品是 LINEPAY_ONLINE（channel_code=LINEPAY）。
INSERT IGNORE INTO mer_account_product (tenant_no, account_no, product_code, status, source, evidence_ref, valid_from)
VALUES ('MAIN', 'PMOSCARLINESB0001', 'LINEPAY_ONLINE', 'OPEN', 'OPS_CONFIRM',
        'file:sandbox-materials/20261113/LINEPAY_TEST', NOW(3));

-- 8) 門店綁定：照舊路由綁 1121、ume早餐店；scene=ONLINE、test_mode=1。
INSERT IGNORE INTO mer_store_binding (tenant_no, binding_no, store_no, channel_code, scene, test_mode, account_no,
                                      merchant_no, bound_by, valid_from)
VALUES ('MAIN', 'SBOSCAR0000000001', 'ST2611210W463ZZ12A',        'LINEPAY', 'ONLINE', 1, 'PMOSCARLINESB0001',
        'PM2026120412000001', 'SQL:oscar-pay-sync-20261204', NOW(3)),
       ('MAIN', 'SBOSCAR0000000002', 'STUME12517541085359112192', 'LINEPAY', 'ONLINE', 1, 'PMOSCARLINESB0001',
        'PM2026120412000001', 'SQL:oscar-pay-sync-20261204', NOW(3));

-- 回讀（在同一事務內核對，再決定 COMMIT / ROLLBACK）
SELECT 'merchant' t, COUNT(*) n FROM mer_platform_merchant WHERE merchant_no LIKE 'PM20261204120000%'
UNION ALL SELECT 'link_verified', COUNT(*) FROM mer_source_link WHERE link_no LIKE 'SLOSCAR%' AND verify_status='VERIFIED'
UNION ALL SELECT 'store', COUNT(*) FROM mer_store WHERE source_entity_ref IN ('MUME88600253990002308','MUME02380159443150569472')
UNION ALL SELECT 'assoc_current', COUNT(*) FROM mer_store_association WHERE association_no LIKE 'SAOSCAR%' AND valid_to IS NULL
UNION ALL SELECT 'member', COUNT(*) FROM mer_membership WHERE membership_no LIKE 'MBOSCAR%'
UNION ALL SELECT 'account_active', COUNT(*) FROM mer_channel_account WHERE account_no='PMOSCARLINESB0001' AND status='ACTIVE' AND verify_status='VERIFIED'
UNION ALL SELECT 'product_open', COUNT(*) FROM mer_account_product WHERE account_no='PMOSCARLINESB0001' AND status='OPEN'
UNION ALL SELECT 'binding_current', COUNT(*) FROM mer_store_binding WHERE binding_no LIKE 'SBOSCAR%' AND valid_to IS NULL;
-- 期望：2 / 2 / 4 / 4 / 2 / 1 / 1 / 2
COMMIT;

-- 帳戶 id（下一步主庫 ENV 憑據 pay_merchant_id 與資格行要用）：
-- SELECT id FROM mer_channel_account WHERE account_no='PMOSCARLINESB0001';

-- 回滾（測試庫、只動本腳本寫的行；按依賴倒序）：
-- DELETE FROM mer_store_binding     WHERE binding_no LIKE 'SBOSCAR%';
-- DELETE FROM mer_account_product   WHERE account_no='PMOSCARLINESB0001';
-- DELETE FROM mer_channel_account   WHERE account_no='PMOSCARLINESB0001';
-- DELETE FROM mer_membership        WHERE membership_no LIKE 'MBOSCAR%';
-- DELETE FROM mer_store_association WHERE association_no LIKE 'SAOSCAR%';
-- DELETE FROM mer_store             WHERE store_no IN ('ST2611210W463ZZ12A','STUME12517541085359112192','STUME12811472160039108608','ST2611247EB2YDAA8E');
-- DELETE FROM mer_source_link       WHERE link_no LIKE 'SLOSCAR%';
-- DELETE FROM mer_platform_merchant WHERE merchant_no LIKE 'PM20261204120000%';
