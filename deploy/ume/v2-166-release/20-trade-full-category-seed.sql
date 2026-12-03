-- 20：平台商品类目种子补到门店交易库 n_trade_full（81 现行交易库）。
-- 依据：design/schema/seed/种子数据清单.md B 类「n_trade.prd_category ← ai_shop_ume.prd_category 6 行」。
-- 现状（12-03 查）：n_trade_full 只有运营 11-24 手建的 2 行（Services / Beauty & Skincare，与原库同编号），
--       零售用的 STANDARD 类目 4 行（CAT200 Household、CAT210 Cleaning、CAT220 Home、CAT280 Stationery & Toys）缺，
--       零售店 1121 建分类时只能选「美容護膚」。
-- 只搬类目：同清单里的 prd_spec_dim / prd_spec_value 在原库是 3 + 9 行 MERCHANT 归属的 QA 数据（商家自建规格），
--       属业务数据不是种子，本脚本不搬（清单同步更正）。
-- 按列拷贝、保留原类目编号；已存在的编号跳过（运营手建的 2 行不动）。新列 disallowed_pay_modes 取空。
-- 可重复执行。回退：DELETE FROM n_trade_full.prd_category WHERE category_no IN ('CAT200','CAT210','CAT220','CAT280') AND created_by='seed-20';
--       （仅限这几行下面还没有商品、门店货架时）
INSERT INTO `n_trade_full`.`prd_category`
  (tenant_no, category_no, parent_no, level, name, name_en, icon, sort, template, attr_template,
   qualification_required, required_code, disallowed_pay_modes, status, deleted, version,
   created_at, created_by, updated_at, updated_by)
SELECT s.tenant_no, s.category_no, s.parent_no, s.level, s.name, s.name_en, s.icon, s.sort, s.template, s.attr_template,
       s.qualification_required, s.required_code, NULL, s.status, s.deleted, 0,
       s.created_at, 'seed-20', CURRENT_TIMESTAMP(3), 'seed-20'
FROM `ai_shop_ume`.`prd_category` s
WHERE s.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM `n_trade_full`.`prd_category` t WHERE t.category_no = s.category_no)
ORDER BY s.level, s.id;

-- 核对：应为 6 行，4 行 created_by='seed-20'
SELECT category_no, parent_no, level, name_en, template, status, created_by
FROM `n_trade_full`.`prd_category` ORDER BY level, category_no;
