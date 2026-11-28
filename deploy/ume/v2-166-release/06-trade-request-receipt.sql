-- 目标库 n_trade_v2（v2 主数据源）。主库自己的请求回执表：餐饮启动校验（PlatformWritePrerequisites）在调用方的库上要求 sys_idempotent，
-- 同实例发件箱模式下只有发件箱 4 张表改到 n_common 核对（本机演练 2026-11-29：缺它即 ready=false）。
-- 结构取自 n_platform.sys_idempotent（与旧库 ai_shop_ume 同为 8 列），只建空表、不拷数据；已存在则跳过。回退：确认为空后 DROP TABLE sys_idempotent;
CREATE TABLE IF NOT EXISTS `sys_idempotent` LIKE `n_platform`.`sys_idempotent`;
