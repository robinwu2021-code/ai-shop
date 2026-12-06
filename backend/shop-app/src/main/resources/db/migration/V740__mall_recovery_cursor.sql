-- 商城恢复调度游标（台湾 P0 S1d，开发文档 §7.1「可选」）。
--
-- MallRecoveryScheduler 按 mall_order.id 游标分批调 DefaultMallRecoveryFacade（每批 ≤500），
-- 扫到底后游标回 0 重来。游标落库是为了重启 / 换实例后接着扫，而不是每次都从头开始。
-- 与 shedlock 同库：多实例由 ShedLock（锁名 mall-recovery）保证同一时刻只有一个实例在推进游标。
-- commerce 此前没有调度状态表，所以新建；一行一个调度名。可重复执行。
CREATE TABLE IF NOT EXISTS mall_recovery_cursor (
    name           VARCHAR(64) NOT NULL COMMENT '调度名，当前只有 mall-recovery',
    after_order_id BIGINT      NOT NULL DEFAULT 0 COMMENT '下一批从 mall_order.id > 此值开始；0 = 从头',
    updated_at     DATETIME(3) NOT NULL COMMENT '最后推进时间',
    PRIMARY KEY (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '商城恢复调度游标';
