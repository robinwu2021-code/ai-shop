CREATE TABLE mch_role_template (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  category VARCHAR(24) NOT NULL,
  sort_no INT NOT NULL,
  availability ENUM('CLOSED','OPEN','ARCHIVED') NOT NULL DEFAULT 'CLOSED',
  audience ENUM('ALL','ALLOWLIST') NOT NULL DEFAULT 'ALLOWLIST',
  published_rev INT UNSIGNED NULL,
  draft_rev INT UNSIGNED NULL,
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0,
  updated_by VARCHAR(64) NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (tenant_no,template_code),
  KEY ix_catalog (tenant_no,availability,sort_no),
  CHECK (availability <> 'OPEN' OR published_rev IS NOT NULL),
  CHECK (template_code <> 'OWNER')
);

CREATE TABLE mch_role_template_rev (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  rev INT UNSIGNED NOT NULL,
  display_name VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applicability JSON NOT NULL,
  published_at DATETIME(3) NULL,
  created_by VARCHAR(64) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,rev)
);

CREATE TABLE mch_role_template_point (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  rev INT UNSIGNED NOT NULL,
  perm_code VARCHAR(128) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,rev,perm_code)
);

CREATE TABLE mch_role_template_scope (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  entity_no VARCHAR(32) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,entity_no),
  KEY ix_entity (tenant_no,entity_no,template_code)
);

CREATE TABLE mch_role_change_log (
  id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  tenant_no VARCHAR(32) NOT NULL,
  entity_no VARCHAR(32) NOT NULL,
  request_no VARCHAR(64) NOT NULL,
  actor_no VARCHAR(64) NOT NULL,
  action_code VARCHAR(32) NOT NULL,
  target_code VARCHAR(32) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  before_data JSON NULL,
  after_data JSON NOT NULL,
  reason VARCHAR(255) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_cmd (tenant_no,entity_no,actor_no,request_no),
  KEY ix_history (tenant_no,entity_no,target_code,created_at)
);

ALTER TABLE mch_role
  ADD COLUMN origin_kind VARCHAR(16) NOT NULL DEFAULT 'CUSTOM',
  ADD COLUMN template_code VARCHAR(32) NULL,
  ADD COLUMN adopted_rev INT UNSIGNED NULL,
  ADD COLUMN reviewed_rev INT UNSIGNED NULL,
  ADD COLUMN adopted_name VARCHAR(32) NULL,
  ADD COLUMN adopted_at DATETIME(3) NULL,
  ADD COLUMN active_source VARCHAR(32) GENERATED ALWAYS AS
    (CASE WHEN deleted=0 AND origin_kind IN ('ADOPTED','LEGACY') THEN template_code END) STORED,
  ADD COLUMN active_name VARCHAR(32) GENERATED ALWAYS AS
    (CASE WHEN deleted=0 AND entity_no<>'*' THEN TRIM(name) END) STORED,
  ADD UNIQUE KEY uk_active_source (tenant_no,entity_no,active_source),
  ADD UNIQUE KEY uk_active_name (tenant_no,entity_no,active_name);

CREATE TABLE mch_role_local (
 tenant_no VARCHAR(32) NOT NULL, entity_no VARCHAR(32) NOT NULL,
 migrated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY (tenant_no,entity_no)
);
UPDATE mch_role SET origin_kind='SHARED' WHERE entity_no='*';

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','MANAGER','CORE',20,'OPEN','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','MANAGER',1,'店长','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','MANAGER',1,'biz:order:view');
INSERT INTO mch_role_template_point VALUES ('MAIN','MANAGER',1,'pos:shift:others');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','CLERK','CORE',30,'OPEN','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','CLERK',1,'收银员','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','CLERK',1,'biz:order:create');
INSERT INTO mch_role_template_point VALUES ('MAIN','CLERK',1,'pay:cash:receive');
INSERT INTO mch_role_template_point VALUES ('MAIN','CLERK',1,'pos:shift:own');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','ORDER_TAKER','BUSINESS',40,'CLOSED','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','ORDER_TAKER',1,'开单员','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','ORDER_TAKER',1,'biz:order:create');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','PICKER','BUSINESS',50,'CLOSED','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','PICKER',1,'理货员','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','PICKER',1,'biz:receive');
INSERT INTO mch_role_template_point VALUES ('MAIN','PICKER',1,'biz:stock');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','COURIER','BUSINESS',60,'CLOSED','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','COURIER',1,'配送员','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','COURIER',1,'biz:delivery:self');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','CS','BUSINESS',70,'CLOSED','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','CS',1,'客服','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','CS',1,'biz:review');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','TECHNICIAN','BUSINESS',80,'CLOSED','ALL',1,NULL,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','TECHNICIAN',1,'技师','',JSON_OBJECT(),NOW(3),'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','TECHNICIAN',1,'biz:service:task:self');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','FINANCE','PROFESSIONAL',90,'CLOSED','ALL',NULL,1,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','FINANCE',1,'财务','',JSON_OBJECT(),NULL,'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','FINANCE',1,'mch:pay:statement');
INSERT INTO mch_role_template_point VALUES ('MAIN','FINANCE',1,'pos:shift:others');
INSERT INTO mch_role_template_point VALUES ('MAIN','FINANCE',1,'pos:shift:dayend');
INSERT INTO mch_role_template_point VALUES ('MAIN','FINANCE',1,'biz:invoice:read');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','PRODUCT_MANAGER','PROFESSIONAL',100,'CLOSED','ALL',NULL,1,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','PRODUCT_MANAGER',1,'商品管理员','',JSON_OBJECT(),NULL,'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','PRODUCT_MANAGER',1,'biz:goods');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','MARKETING','PROFESSIONAL',110,'CLOSED','ALL',NULL,1,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','MARKETING',1,'营销专员','',JSON_OBJECT(),NULL,'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','MARKETING',1,'biz:campaign');

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
VALUES ('MAIN','RECEPTIONIST','PROFESSIONAL',120,'CLOSED','ALL',NULL,1,'SYS:V7');
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
VALUES ('MAIN','RECEPTIONIST',1,'前台接待','',JSON_OBJECT(),NULL,'SYS:V7');
INSERT INTO mch_role_template_point VALUES ('MAIN','RECEPTIONIST',1,'biz:booking:view');
INSERT INTO mch_role_template_point VALUES ('MAIN','RECEPTIONIST',1,'biz:booking:manage');
