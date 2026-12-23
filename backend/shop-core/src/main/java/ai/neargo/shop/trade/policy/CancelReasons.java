package ai.neargo.shop.trade.policy;

/**
 * 取消原因最多多长。原因要写进订单流水 {@code ord_status_log.label}，那一列 64 宽，超了写库会失败，
 * 所以各入口在入参就挡住（TDD-收银读端补字段与小修 §2.6）。
 */
public final class CancelReasons {

    /** 原样写进流水的入口：等于列宽 */
    public static final int MAX = 64;

    /** 会在前面加「平台代客取消：」「商家取消：」的入口：给前缀留出位置 */
    public static final int MAX_WITH_PREFIX = 50;

    private CancelReasons() {
    }
}
