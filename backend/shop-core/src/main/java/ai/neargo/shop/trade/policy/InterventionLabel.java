package ai.neargo.shop.trade.policy;

/**
 * 运营人工干预写进订单流水的那句话。流水 {@code ord_status_log.label} 64 宽，
 * 改了这里的固定文字，备注的上限要跟着算（TDD-收银读端补字段与小修 §2.6）。
 */
public final class InterventionLabel {

    /** 列宽 64，减去固定文字 10 与最长的一对状态词 FULFILLING、COMPLETED 共 19 */
    public static final int MAX_REMARK = 35;

    private InterventionLabel() {
    }

    public static String of(String from, String to, String remark) {
        return "人工干预（" + from + " → " + to + "）：" + remark.trim();
    }
}
