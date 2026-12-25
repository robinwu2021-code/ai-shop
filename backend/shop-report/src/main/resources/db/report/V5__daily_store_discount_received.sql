-- 门店日汇总补优惠与实收两列（TDD-B端报表库与日结 §19，缺陷 D46）。
-- 可空：加列之前算的日子没有统计过这两个数，读出来是空，不是 0；把 shop.report.rollback-days 调大重算一次就补上。
ALTER TABLE rpt_daily_store ADD COLUMN (
    discount_amount BIGINT NULL COMMENT '成交单的优惠合计，最小货币单位；空 = 没统计过',
    received_amount BIGINT NULL COMMENT '实收 = 收 - 退 - 退回的异常收款，不含储值充值，最小货币单位；空 = 没统计过'
);
