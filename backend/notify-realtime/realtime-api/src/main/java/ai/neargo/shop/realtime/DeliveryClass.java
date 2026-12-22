package ai.neargo.shop.realtime;

/** 投递类（TDD-实时通知模块SSE §2.4）。 */
public enum DeliveryClass {
    /** 只推信号，端拉视图；丢了靠连上全量与 30 秒兜底 */
    REFRESH,
    /** 只叫醒，端走业务方自己的租约 claim / ack */
    TASK,
    /** 推内容，本模块收件箱保证至少一次，端执行后 ack */
    MESSAGE,
    /** 推内容 + 游标（保留，本期不经本模块） */
    FEED
}
