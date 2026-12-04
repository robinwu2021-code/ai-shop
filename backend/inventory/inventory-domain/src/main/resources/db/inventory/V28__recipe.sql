-- 配方：维护、发布、按时点取生效版本（TDD-进销存独立服务与多业态 §2.34）。
--
-- 取 08-n_inventory.sql 的 inv_recipe / inv_recipe_line / inv_recipe_adjustment，按服务库约定改：
-- tenant_no / entity_no 换成 owner_id（凭证业主）；不要 deleted / version（同 InvEntity 的理由）；
-- 头表每一版一行（草稿 version_no 为空），加 definition_hash 版本摘要；成品是宿主 SKU 号，行物料是服务物料号。
CREATE TABLE inv_recipe (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id VARCHAR(32) NOT NULL COMMENT '所属业主',
    recipe_no VARCHAR(32) NOT NULL COMMENT '配方版本编号，每一版一个号，业务单据（计划分支 recipeRevisionNo）记它',
    store_no VARCHAR(32) NOT NULL COMMENT '宿主门店编号',
    sku_no VARCHAR(32) NOT NULL COMMENT '宿主销售规格 SKU 号（与物料 external_ref 同一套编号）',
    recipe_code VARCHAR(32) NOT NULL COMMENT '配方变体：DEFAULT 或受控的变体码',
    yield_qty DECIMAL(18,6) NOT NULL COMMENT '基准产出数量，正数',
    yield_unit VARCHAR(16) NOT NULL COMMENT '产出单位',
    version_no INT NULL COMMENT '版本号，同一门店 + SKU + 变体内递增；草稿为空',
    status VARCHAR(10) NOT NULL COMMENT 'DRAFT 草稿 / ACTIVE 已发布（不可改）',
    effective_from DATETIME NULL COMMENT '生效起（UTC）',
    effective_to DATETIME NULL COMMENT '生效止（UTC，不含）；空表示一直有效',
    definition_hash VARCHAR(64) NOT NULL COMMENT '版本摘要：同内容同摘要（ExactFacts.recipeHash）',
    std_cost_minor BIGINT NULL COMMENT '单份标准成本，最小货币单位（保留，本期为空）',
    currency VARCHAR(3) NULL COMMENT '成本币种（保留，本期为空）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64) NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by VARCHAR(64) NULL,
    UNIQUE KEY uk_recipe_no (owner_id, recipe_no),
    UNIQUE KEY uk_recipe_version (owner_id, store_no, sku_no, recipe_code, version_no),
    KEY ix_recipe_effective (owner_id, store_no, sku_no, recipe_code, effective_from)
) COMMENT='配方：一个商品要用哪些物料；每一版一行';

CREATE TABLE inv_recipe_line (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id VARCHAR(32) NOT NULL COMMENT '所属业主',
    recipe_no VARCHAR(32) NOT NULL COMMENT '所属配方版本编号',
    line_no VARCHAR(32) NOT NULL COMMENT '配方行编号，宿主给，同一版内唯一',
    item_ref VARCHAR(32) NOT NULL COMMENT '服务物料号（inv_item.item_id）',
    qty DECIMAL(18,6) NOT NULL COMMENT '每基准产出的净用量',
    unit VARCHAR(16) NOT NULL COMMENT '物料基本单位',
    conversion_ref VARCHAR(64) NULL COMMENT '单位换算引用（保留，本期为空）',
    loss_rate DECIMAL(12,6) NOT NULL COMMENT '损耗率，0 <= 损耗率 < 1',
    material_definition_hash VARCHAR(64) NOT NULL COMMENT '保存时的物料定义摘要（ExactFacts.definitionHash）',
    sort_no INT NOT NULL COMMENT '行顺序',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64) NOT NULL,
    UNIQUE KEY uk_recipe_line (owner_id, recipe_no, line_no)
) COMMENT='配方行：物料、用量、损耗率';

CREATE TABLE inv_recipe_adjustment (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id VARCHAR(32) NOT NULL COMMENT '所属业主',
    recipe_no VARCHAR(32) NOT NULL COMMENT '所属配方版本编号',
    option_item_no VARCHAR(32) NOT NULL COMMENT '触发调整的选配项编码（宿主给）',
    target_line_no VARCHAR(32) NOT NULL COMMENT '被调整的配方行',
    action VARCHAR(16) NOT NULL COMMENT 'SET 设为 / ADD 增加 / REMOVE 去掉',
    qty DECIMAL(18,6) NULL COMMENT '设为或增加的量（非负）；去掉时为空',
    unit VARCHAR(16) NOT NULL COMMENT '单位，与目标行一致',
    sort_no INT NOT NULL COMMENT '调整顺序',
    option_identity_hash VARCHAR(64) NULL COMMENT '选配项来源语义身份摘要（宿主给，原样保存）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64) NOT NULL,
    UNIQUE KEY uk_recipe_adjustment (owner_id, recipe_no, option_item_no, target_line_no)
) COMMENT='配方选配增减';
