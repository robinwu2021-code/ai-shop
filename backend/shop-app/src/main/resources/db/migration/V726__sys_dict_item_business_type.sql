-- 经营类型与子行业并入统一字典 sys_dict_item（TDD-基础能力库对齐 §2.2 1b 续二）。
-- 单库部署时公共能力句柄未绑定、指向主库，代码从主库读写 sys_dict_item。建表照设计 docs/technical/design/schema/ddl/02-n_common.sql
-- （排序规则不写死，跟随库默认，与旧表 sys_store_industry 的建法一致，回填按编码比较不会混用排序规则）。
-- 已拆库的环境（n_common 已按设计建表并灌种子）不跑本迁移。
-- 回填口径同种子清单 B：行业行即经营类型（TYPE），子行业挂在所属经营类型下（SUB）；不是经营类型的行业及其子行业不进新树。
-- 旧表 sys_store_industry 不删，代码不再读写；退役另做。
CREATE TABLE IF NOT EXISTS sys_dict_item (
  id bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  tenant_no varchar(32) DEFAULT NULL COMMENT '租户编号',
  dict_type varchar(32) DEFAULT NULL COMMENT '字典类型：BUSINESS_TYPE 经营类型与子行业 / ONBOARD_INDUSTRY 进件行业 / LEGAL_FORM 主体类型 / MARKET 市场 / REGION 行政区划 / UOM 计量单位 / AUTH_CODE 类目授权码 / CHANNEL_PRODUCT 渠道产品 / PAY_CHANNEL 支付渠道 / PAY_PRODUCT 支付产品',
  item_code varchar(32) DEFAULT NULL COMMENT '条目编码，同一字典类型内唯一，如 TW、FRESH_VEG、NEWEBPAY、kg',
  parent_code varchar(32) DEFAULT NULL COMMENT '上级条目编码：子行业挂经营类型、区划挂上级区划、支付产品挂支付渠道；顶层为空',
  item_level varchar(16) DEFAULT NULL COMMENT '层级：经营类型为 TYPE / SUB；区划为 PROVINCE / CITY / DISTRICT / STREET / VILLAGE；其他类型为空',
  name varchar(64) DEFAULT NULL COMMENT '默认展示名',
  name_i18n json NULL COMMENT '多语言名称，如 {"zh-CN":..., "zh-TW":..., "en":...}',
  market varchar(8) DEFAULT NULL COMMENT '适用市场码（CN / TW / AE 等）；空 = 不限市场',
  attrs json NULL COMMENT '按字典类型而异的属性',
  sort_no int DEFAULT NULL COMMENT '展示顺序',
  status varchar(10) DEFAULT NULL COMMENT '启停：ENABLED 启用 / DISABLED 停用；停用只影响新选择，存量不动',
  source varchar(16) DEFAULT NULL COMMENT '条目来源：OFFICIAL 官方或平台维护 / MERCHANT 商家补录（目前只有行政区划会有）',
  owner_entity_no varchar(32) DEFAULT NULL COMMENT '商家补录待确认期间只对这家主体可见；确认后置空转为全网共享',
  review_status varchar(10) DEFAULT NULL COMMENT '商家补录条目的确认结果：PENDING 待确认 / APPROVED 已通过 / REJECTED 已驳回',
  reject_reason varchar(255) DEFAULT NULL COMMENT '驳回理由，原样回给商家',
  remark varchar(255) DEFAULT NULL COMMENT '给运营看的说明',
  deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  created_by varchar(32) DEFAULT NULL COMMENT '创建人',
  updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  updated_by varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='统一字典：经营类型与子行业、进件行业、主体类型、市场、行政区划、计量单位、类目授权码、渠道产品、支付渠道、支付产品各是一个字典类型';

INSERT INTO sys_dict_item (tenant_no, dict_type, item_code, parent_code, item_level, name, name_i18n,
                             sort_no, status, source, deleted, version, created_at, created_by, updated_at, updated_by)
SELECT i.tenant_no, 'BUSINESS_TYPE', i.industry_code, NULL, 'TYPE', i.name_zh,
       IF(i.name_en IS NULL, JSON_OBJECT('zh-CN', i.name_zh, 'zh-TW', i.name_tw),
          JSON_OBJECT('zh-CN', i.name_zh, 'zh-TW', i.name_tw, 'en', i.name_en)),
       i.sort, IF(i.enabled = 1, 'ENABLED', 'DISABLED'), 'OFFICIAL', 0, 0, UTC_TIMESTAMP(), 'SYSTEM', UTC_TIMESTAMP(), 'SYSTEM'
FROM sys_store_industry i
WHERE i.sub_industry_code = '' AND i.industry_code = i.business_type_code AND i.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_dict_item d WHERE d.tenant_no = i.tenant_no
                  AND d.dict_type = 'BUSINESS_TYPE' AND d.item_code = i.industry_code);

INSERT INTO sys_dict_item (tenant_no, dict_type, item_code, parent_code, item_level, name, name_i18n,
                             sort_no, status, source, deleted, version, created_at, created_by, updated_at, updated_by)
SELECT s.tenant_no, 'BUSINESS_TYPE', s.sub_industry_code, s.industry_code, 'SUB', s.name_zh,
       IF(s.name_en IS NULL, JSON_OBJECT('zh-CN', s.name_zh, 'zh-TW', s.name_tw),
          JSON_OBJECT('zh-CN', s.name_zh, 'zh-TW', s.name_tw, 'en', s.name_en)),
       s.sort, IF(s.enabled = 1, 'ENABLED', 'DISABLED'), 'OFFICIAL', 0, 0, UTC_TIMESTAMP(), 'SYSTEM', UTC_TIMESTAMP(), 'SYSTEM'
FROM sys_store_industry s
WHERE s.sub_industry_code <> '' AND s.deleted = 0
  AND EXISTS (SELECT 1 FROM sys_dict_item p WHERE p.tenant_no = s.tenant_no AND p.dict_type = 'BUSINESS_TYPE'
              AND p.item_level = 'TYPE' AND p.item_code = s.industry_code)
  AND NOT EXISTS (SELECT 1 FROM sys_dict_item d WHERE d.tenant_no = s.tenant_no
                  AND d.dict_type = 'BUSINESS_TYPE' AND d.item_code = s.sub_industry_code);
