-- 零售 G07（TDD-上下架以门店层为准）：被平台压下要有自己的标记，不再靠 audit_reason 的文字与驳回区分。
-- 只加列，已有行为 0；存量按原因前缀补标记的办法在 TDD §3。V9 由打印事实那条迁移占用。
ALTER TABLE prd_goods
  ADD COLUMN `platform_suspended` tinyint NOT NULL DEFAULT 0 COMMENT '是否被平台压下（强制下架或平台下架）：1 是；过审或商家重新上架时清零' AFTER `audit_reason`;
