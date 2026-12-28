-- InvoiceServiceMysqlTest 的历史平台依赖，只用于隔离回放，不是现行 n_base 的角色结构。
CREATE TABLE mch_role (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, entity_no VARCHAR(64), builtin TINYINT,
  role_code VARCHAR(32), deleted TINYINT, perms JSON, updated_at DATETIME(3), version BIGINT
);
INSERT INTO mch_role(entity_no,builtin,role_code,deleted,perms,version)
VALUES ('*',1,'MANAGER',0,JSON_ARRAY('biz:print:read'),0),('*',1,'CLERK',0,JSON_ARRAY(),0);
CREATE TABLE sys_function_point (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, point_code VARCHAR(64) NOT NULL UNIQUE,
  function_code VARCHAR(64), name VARCHAR(64), group_name VARCHAR(64), href VARCHAR(255),
  ui_perm_code VARCHAR(64), perm_code VARCHAR(64), backend_status VARCHAR(32),
  ui_ready TINYINT, matrix_code VARCHAR(32), point_type VARCHAR(16), sort INT,
  created_at DATETIME, updated_at DATETIME
);
CREATE TABLE sys_role_point (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, role_code VARCHAR(64), point_code VARCHAR(64),
  end_code VARCHAR(16), created_at DATETIME, updated_at DATETIME,
  UNIQUE KEY uk_role_point (role_code, point_code, end_code)
);
