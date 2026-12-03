package ai.neargo.shop.payclient.nearpay;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

/**
 * near-pay 还没有接口、主应用暂时下线的能力（TDD-主应用对接near-pay-v2 §2.1 ⑤，§1.2–§1.4）。
 *
 * <p>未接回的能力一律抛 {@link ErrorCode#PAY_STANDALONE_UNAVAILABLE}，消息回显能力名（用户 2026-12-03：不悄悄走本地库、
 * 不做临时方案）。接回一项 = 换成远程实现 + 删掉这里的一行；还有引用就编译不过，不会漏。
 */
public enum NearPayCapability {

    /** 通道目录：可付通道、通道币种、支付方式（§1.3，待 near-pay 内部只读口） */
    CHANNEL_CATALOG("支付通道目录"),
    /** 收银台支付操作：prepare / initiate / query / confirmOffline */
    CASHIER_OPERATION("收银台支付操作"),
    /** 市场主数据写：汇率与启停（读按用户决定固定台湾，D2） */
    MARKET_WRITE("市场汇率与启停"),
    /** 自营主体未结算敞口（来自结算单） */
    SELF_OPERATED_EXPOSURE("自营结算敞口"),
    /** 积分退款恢复要核对的已验支付快照（积分归属待 D1） */
    POINTS_PAYMENT_SNAPSHOT("积分支付快照"),
    /** 本地支付单开立 / 入账（只剩 near-pay 的普通收款） */
    LOCAL_PAYMENT("本地支付单"),
    /** 结算单生成与分账回退 */
    SETTLEMENT("结算单生成"),
    /** 零售单售后退款：准备 / 确认 / 撤销 / 派发 / 刷新 / 入账 / 凭据 / 查询 */
    RETAIL_REFUND("售后退款"),
    /** 按订单查支付币种 */
    PAYMENT_CURRENCY("支付币种查询"),
    /** 平台商城资金流水报表 */
    PLATFORM_MALL_CASH_REPORT("platform-mall-cash-report"),
    /** 运营退款两人复核结果回写：v1 {@code approval-outcome} 在 v2 没有（§1.2） */
    REFUND_APPROVAL_OUTCOME("退款复核结果回写"),
    /** B 端门店应用授权查询：v1 在 v2 固定 409，v2 只有会话认证口（§1.2，D4） */
    APP_GRANT_QUERY("门店应用授权查询"),
    /** B 端门店应用授权撤销：同上，且改为按 appNo 撤销（D4） */
    APP_GRANT_REVOKE("门店应用授权撤销");

    private final String label;

    NearPayCapability(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 本能力不可用，消息回显能力名 */
    public BizException unavailable() {
        return unavailable(label);
    }

    /** 同上，消息换成更细的操作名（同一能力下的不同操作，如「售后退款确认」） */
    public BizException unavailable(String operation) {
        return BizException.of(ErrorCode.PAY_STANDALONE_UNAVAILABLE, operation);
    }
}
