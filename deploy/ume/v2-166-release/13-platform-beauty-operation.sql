-- 【作废 2026-12-03】不要执行：预约操作表已改走交易句柄（75499fe45），改用 19-trade-full-beauty-operation.sql 建到 n_trade_full。
-- 13：主库句柄连 n_platform 的拓扑（.80/.81 现行，主库运行时表都在 n_platform）下，美业的预约操作表跟随主库（2026-11-29，待用户确认后执行）。
-- 原因：美业启动核对要求主库有 bty_appointment_operation；它在 n_trade_v2（0 行），而 .80 拓扑的主库是 n_platform。
-- 过渡表：属防重（美业-预约功能 Y9），防重方案定后与 n_trade_v2 那张一起退役。结构照 n_trade_v2 原样，空表。
-- 回退：DROP TABLE n_platform.bty_appointment_operation;（确认无数据后）
CREATE TABLE n_platform.bty_appointment_operation LIKE n_trade_v2.bty_appointment_operation;
