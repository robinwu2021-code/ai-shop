-- Install only into the disposable local schema clone before the compatibility DDL.
-- AES-GCM fixture generated independently with Python cryptography and synthetic inputs.
START TRANSACTION;
INSERT INTO sec_master_key(id,kms_key_id,provider,namespace,env,status,active_key)
 VALUES (80501609,'compat-preexisting-env','ENV','PAY','PRODUCTION','ACTIVE','PAY|PRODUCTION');
INSERT INTO sec_key(id,namespace,name,owner_type,owner_id,direction,key_usage,algorithm,material_type,env,status,current_version,use_count)
 VALUES (80501609,'PAY','Fixture','PAY_MERCHANT',80501609,'INBOUND','API_KEY','HMAC_SHA256','SYMMETRIC_SECRET','PRODUCTION','ACTIVE',1,0);
INSERT INTO sec_secret_blob(id,namespace,purpose,owner_type,owner_id,env,cipher_text,data_key_cipher,sec_master_key_id,algorithm,aad_sha256)
 VALUES (80501609,'PAY','KEY_MATERIAL','KEY_VERSION',80501609,'PRODUCTION','CAgICAgICAgICAgIWTgq+4VVh5HzTgYSmACr8t5pKdHerTDqh0VrnBOCOejWPC+F+l1ht9aSSDENg70MbWXbiP+SKRfmtpo=','CQkJCQkJCQkJCQkJ/xQkIyZ75Evs4yFMZh0kdvdUg2NlA24FSce9YrQDkOnYvVFh71/mvBcaBqtgptUV',80501609,'AES-256-GCM','a2a23052c027f64bb137cca3c01ce9c663ccefde959d12f9876bddc49cc8ac01');
INSERT INTO sec_key_version(id,sec_key_id,version_index,status,active_key,sec_secret_blob_id,fingerprint,source,storage_tier,entered_by)
 VALUES (80501609,80501609,1,'ACTIVE','80501609',80501609,'test-fingerprint','UPLOADED','L2','fixture');
COMMIT;
