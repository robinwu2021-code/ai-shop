-- 点餐、结账、退菜的表换到行业库与交易库（docs/technical/TDD-餐饮点餐表换行业库.md）。
-- 单库开发环境把 V1–V39 建的旧结构改成和 deploy/ume/food-tables/01、03 同一套列与表；三个库分开时，
-- 行业库与交易库由那两份脚本建，这里只改主库里不再用的旧表。

-- 1 金额列改名：引用旧列名的检查约束要先去掉
ALTER TABLE fnb_business_share_plan DROP CHECK fnb_business_share_plan_chk_1;
ALTER TABLE fnb_business_share_plan
  RENAME COLUMN original_amount_minor TO original_amount,
  RENAME COLUMN effective_amount_minor TO effective_amount;
ALTER TABLE fnb_business_share_plan ADD CONSTRAINT ck_fnb_business_share_plan_1 CHECK (original_amount >= 0);
ALTER TABLE fnb_settlement RENAME COLUMN due_minor TO due_amount;
ALTER TABLE fnb_settlement_item RENAME COLUMN due_minor TO due_amount;
ALTER TABLE fnb_core_line_allocation RENAME COLUMN core_amount_minor TO core_amount;

-- 2 新列
ALTER TABLE fnb_order_batch
  ADD COLUMN table_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '桌台编号；外带、外送为空',
  ADD KEY ix_order_batch_table (entity_no, store_no, table_no, created_at);
UPDATE fnb_order_batch SET table_no = JSON_UNQUOTE(JSON_EXTRACT(frozen_request, '$.tableNo'))
 WHERE table_no IS NULL AND JSON_TYPE(JSON_EXTRACT(frozen_request, '$.tableNo')) = 'STRING';
ALTER TABLE fnb_order_line
  ADD COLUMN unit_amount BIGINT NULL COMMENT '单价，最小货币单位',
  ADD COLUMN receivable_amount BIGINT NULL COMMENT '这一行应收，最小货币单位',
  ADD COLUMN currency CHAR(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '币种；有金额时必填',
  ADD CONSTRAINT ck_fnb_order_line_2
    CHECK ((unit_amount IS NULL AND receivable_amount IS NULL) OR currency IS NOT NULL),
  ADD CONSTRAINT ck_fnb_order_line_3 CHECK (receivable_amount IS NULL OR receivable_amount >= 0);
ALTER TABLE fnb_check
  ADD COLUMN current_settlement_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL
    COMMENT '正在进行的结账单号；没有在结账时为空';

-- 3 一张预点单同时只有一辆没下单的车：多出来的旧车先关掉，只留最新一辆
UPDATE fnb_check_cart c
  JOIN (SELECT entity_no, store_no, check_no, MAX(id) AS keep_id FROM fnb_check_cart
         WHERE check_no IS NOT NULL AND status IN ('OPEN','SUBMITTING') AND deleted = 0
         GROUP BY entity_no, store_no, check_no) k
    ON k.entity_no = c.entity_no AND k.store_no = c.store_no AND k.check_no = c.check_no
   SET c.status = 'CLOSED', c.version = c.version + 1, c.updated_by = 'SYSTEM', c.updated_at = NOW(3)
 WHERE c.status IN ('OPEN','SUBMITTING') AND c.deleted = 0 AND c.id <> k.keep_id;
ALTER TABLE fnb_check_cart
  ADD COLUMN submit_request_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL
    COMMENT '锁住这辆车的下单请求；没在下单时为空',
  ADD COLUMN open_check_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin
    GENERATED ALWAYS AS (IF(status IN ('OPEN','SUBMITTING') AND deleted = 0, check_no, NULL)) VIRTUAL
    COMMENT '自动算出，不写入：没下单时才有值，保证一张预点单只有一辆',
  ADD UNIQUE KEY uk_check_cart_open_check (entity_no, store_no, open_check_no);

-- 4 代客授权并进会话
ALTER TABLE fnb_guest_session
  ADD COLUMN party_kind VARCHAR(16) NULL COMMENT '代客方种类：GUEST、DEVICE；普通扫码会话为空',
  ADD COLUMN display_name VARCHAR(64) NULL COMMENT '代客方显示名',
  ADD COLUMN issued_by VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '批准人',
  ADD COLUMN device_generation BIGINT NULL COMMENT '建会话时的设备凭证代数';
UPDATE fnb_guest_session s
  JOIN fnb_identity_authorization a
    ON a.entity_no = s.entity_no AND a.store_no = s.store_no AND a.session_no = s.session_no AND a.deleted = 0
   SET s.party_kind = a.kind, s.display_name = a.display_name, s.issued_by = a.issued_by,
       s.device_generation = IF(a.kind = 'DEVICE', a.device_generation, NULL),
       s.revoked_at = IF(a.status = 'ACTIVE', s.revoked_at, COALESCE(s.revoked_at, a.updated_at));
ALTER TABLE fnb_guest_session
  ADD CONSTRAINT ck_fnb_guest_session_1 CHECK ((party_kind IS NULL) = (issued_by IS NULL)),
  ADD CONSTRAINT ck_fnb_guest_session_2 CHECK (party_kind IS NULL OR party_kind <> 'DEVICE'
    OR (device_no IS NOT NULL AND device_generation IS NOT NULL));

-- 5 操作防重与退菜操作记录
CREATE TABLE `fnb_operation_receipt` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作编号',
  `object_type` varchar(32) NOT NULL COMMENT '对象种类：CHECK 预点单、ORDER_BATCH 批次、RESERVATION 订位、QUEUE 排队、IDENTITY 代客与设备等',
  `object_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对象编号；动手前还没有对象时填操作人编号，如代客入座',
  `action` varchar(32) NOT NULL COMMENT '动作，如 OPEN_CHECK、CANCEL_PLACEMENT',
  `request_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键，或请求键的摘要',
  `request_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求内容摘要；同一个键内容不同则拒绝',
  `result_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '做完之后内容的摘要',
  `result_json` mediumtext DEFAULT NULL COMMENT '第一次的结果原文，重送时要返回原结果的动作才填，不含凭证明文；先插入、做完再补',
  `operator_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人',
  `reason` varchar(255) DEFAULT NULL COMMENT '原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_operation_receipt_no` (`operation_no`),
  UNIQUE KEY `uk_operation_receipt_request` (`entity_no`,`store_no`,`object_type`,`object_no`,`action`,`request_no`),
  KEY `ix_operation_receipt_request` (`entity_no`,`store_no`,`object_type`,`action`,`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮操作的防重记录：和业务同一个事务写，同一操作重送时不再做一次；留痕另写平台审计日志';

CREATE TABLE `fnb_return_action` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作编号',
  `return_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '退菜单编号',
  `action` varchar(32) NOT NULL COMMENT '动作：CANCEL 撤回、REJECT 拒绝、HANDLED 厨房处理',
  `request_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键，或请求键的摘要',
  `request_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求内容摘要；同一个键内容不同则拒绝',
  `result_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '做完之后内容的摘要',
  `operator_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人',
  `reason` varchar(255) DEFAULT NULL COMMENT '原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_return_action_no` (`operation_no`),
  UNIQUE KEY `uk_return_action_request` (`entity_no`,`store_no`,`return_no`,`action`,`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='退菜单的操作记录与防重：撤回、拒绝、厨房处理各一条，和退菜单同一个事务写';

-- 撤单原来靠动作日志防重：没走完的撤单要能接着做
INSERT INTO fnb_operation_receipt(tenant_no, entity_no, store_no, operation_no, object_type, object_no, action,
    request_no, request_hash, result_hash, operator_no, reason, created_at, created_by, updated_at, updated_by)
SELECT tenant_no, entity_no, store_no, action_no, object_type, object_no, action,
    request_no, before_ref, after_ref, operator_no, reason, created_at, created_by, updated_at, updated_by
  FROM fnb_action_log WHERE object_type = 'ORDER_BATCH' AND action = 'CANCEL_PLACEMENT' AND deleted = 0;
