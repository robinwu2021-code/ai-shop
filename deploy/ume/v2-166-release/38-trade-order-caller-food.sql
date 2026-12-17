-- 38：餐饮单补行业码 caller=FOOD（Pocket 订单页完整方案 S03；ai-shop 分支 claude/order-page-b1）。
--     **未经用户批准不得在 .61 执行**。库：n_trade_full（先 USE n_trade_full，或以它为默认库连接）。
--     只改数据，不改结构：caller 为空、履约是堂食（DINE_IN）的子单记 FOOD，主单跟着它的子单记 FOOD。
--     起因：餐饮建单（IndustryOrderServiceImpl）此前没写 caller，「零售」列表口径（RETAIL 连同空值）把餐饮单算进零售。
--     新包起建单就写 caller；本脚本只补旧行。外带自取的餐饮单（STORE_PICKUP）从交易库认不出行业，不补，见末尾核对。
-- 可重复执行：只动 caller 为空的行。
-- 前后：与换包无先后要求（旧包不按 caller=FOOD 筛，读到也无害）。
-- 回退：按第 0 步留下的单号清单把 caller 改回 NULL（只有这一列被改）。

-- 0. 核对与留底：将被改的行（先存下单号清单，回退用）
SELECT DATABASE() AS db;
SELECT s.sub_order_no, s.order_no, s.store_no, s.status, s.created_at
  FROM ord_sub_order s
 WHERE s.caller IS NULL AND s.fulfillment = 'DINE_IN';
SELECT o.order_no, o.status, o.created_at
  FROM ord_order o
 WHERE o.caller IS NULL
   AND EXISTS (SELECT 1 FROM ord_sub_order s WHERE s.order_no = o.order_no AND s.caller IS NULL AND s.fulfillment = 'DINE_IN');

-- 1. 子单：堂食即餐饮
UPDATE ord_sub_order SET caller = 'FOOD'
 WHERE caller IS NULL AND fulfillment = 'DINE_IN';

-- 2. 主单：全部子单都是 FOOD 的才记 FOOD（混合单不猜）
UPDATE ord_order o SET o.caller = 'FOOD'
 WHERE o.caller IS NULL
   AND EXISTS (SELECT 1 FROM ord_sub_order s WHERE s.order_no = o.order_no)
   AND NOT EXISTS (SELECT 1 FROM ord_sub_order s WHERE s.order_no = o.order_no AND (s.caller IS NULL OR s.caller <> 'FOOD'));

-- 3. 复核：堂食子单应全部有 caller；看剩下 caller 为空的单按履约方式分布（外带餐饮单会留在 STORE_PICKUP 里）
SELECT COUNT(*) AS dine_in_without_caller FROM ord_sub_order WHERE caller IS NULL AND fulfillment = 'DINE_IN';
SELECT fulfillment, COUNT(*) AS rows_without_caller FROM ord_sub_order WHERE caller IS NULL GROUP BY fulfillment;
