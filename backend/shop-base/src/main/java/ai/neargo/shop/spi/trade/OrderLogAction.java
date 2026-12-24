package ai.neargo.shop.spi.trade;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 操作纪录里每一种操作的固定代号（TDD-线上单当面收款与备注取消 §2.10），存 {@code ord_status_log.action_code}。
 *
 * <p>端上按代号翻译，所以代号与参数名一旦发出就不改名、不改意思；新操作加新代号，并补进 TDD 的代号表。
 * 模板就是 {@code label} 的中文原文，花括号里是参数名。
 */
public enum OrderLogAction {

    // 下单与接单
    ORDER_PLACED("已下单，待付款"),
    ORDER_PLACED_BY_PLATFORM("代客下单：{reason}"),
    ORDER_PLACED_BY_PLATFORM_NEW_BUYER("代客下单：{reason}（并为该手机号新建了账号）"),
    ORDER_ACCEPTED_UNPAID("已接单，待处理（未收款）"),
    CHANNEL_ORDER_ACCEPTED("渠道已接单，待处理"),

    // 付款
    POINTS_ACCEPTED("积分受理完成"),
    PAYMENT_SUCCEEDED("支付成功"),
    PAID_AWAITING_SERVICE("支付成功，待服务"),
    PAID_USE_WITH_CODE("支付成功，凭码到店使用"),
    PAID_AWAITING_PREPARATION("支付成功，待备货"),
    OFFLINE_PAYMENT_CONFIRMED("商家确认已收到线下货款"),
    COUNTER_PAID("门店当面收款"),
    COUNTER_PAID_AWAITING_SERVICE("门店当面收款，待服务"),
    COUNTER_PAID_AWAITING_MEAL("门店当面收款，待备餐"),
    COUNTER_PAID_IN_FULL(null),
    DINE_BILL_MERGED("已并入整桌结帐 {bills}"),
    DINE_BILLS_MERGED("已并入整桌结帐 {firstBill} 等 {count} 张"),
    DINE_BILL_WRITTEN_OFF("整桌已作废，未收"),
    DINE_BILL_ALL_RETURNED("菜已全退，没有应收"),
    DINE_BILL_COMPLIMENTARY("整桌免单，没有应收"),

    // 取消与关单
    ORDER_CANCELLED_BY_BUYER("订单已取消", "reason"),
    ORDER_CANCELLED_BY_PLATFORM("平台代客取消：{reason}"),
    ORDER_CANCELLED_BY_MERCHANT("商家取消：{reason}"),
    ORDER_CANCELLED_BY_STAFF("{reason}"),
    PAYMENT_TIMED_OUT("支付超时"),
    ORDER_CLOSED_TIMED_OUT("支付超时，订单关闭"),
    PAYMENT_CLOSED_NOT_FOUND("对账自查：通道确认无此单"),
    ORDER_CLOSED_NOT_FOUND("对账自查：通道确认无此单，订单关闭"),
    PAYMENT_CLOSED("{reason}"),
    ORDER_CLOSED("{reason}，订单关闭"),

    // 备货、配送与核销
    PREPARATION_STARTED("商家开始备货"),
    SHIPPED("商家发货：{waybillNo}"),
    WAYBILL_CHANGED("商家改快递单号：{oldWaybillNo} → {waybillNo}"),
    WAYBILL_CORRECTED("更正运单（原 {oldWaybillNo}）{reason}"),
    DELIVERY_STARTED("商家开始配送"),
    DELIVERED_BY_MERCHANT("商家标记送达"),
    RIDER_PICKED_UP("骑手已领取"),
    FULFILLMENT_METHOD_CHANGED("配送方式由 {from} 改为 {to}：{reason}"),
    ARRIVED_AT_PICKUP("已到自提点，可来取货"),
    PICKUP_DAMAGE_REPORTED("自提点上报破损：{note}"),
    PICKUP_DAMAGE_REPORTED_NO_NOTE("自提点上报破损：无说明"),
    PICKUP_SHORTAGE_REPORTED("自提点上报短少：{note}"),
    PICKUP_SHORTAGE_REPORTED_NO_NOTE("自提点上报短少：无说明"),
    PICKED_UP("已取货"),
    VERIFIED("已核销"),
    VERIFIED_AWAITING_BUYER("已核销，等待买家确认收货"),
    NEIGHBOR_PICKUP_VERIFIED("邻里自提核销"),
    STORE_PICKUP_VERIFIED("门店自提核销"),
    SERVICE_COMPLETED("到店服务完成"),
    INDUSTRY_LINES_DELIVERED("行业原行交付完成"),
    FULFILLED_AFTER_REDUCTION("原源减量后履约责任已满足"),
    FULFILLED_AFTER_LINE_REFUND("没做的份数已退，其余已交完"),
    RECEIPT_CONFIRMED("确认收货"),
    RECEIPT_AUTO_ON_SIGNED("物流签收后自动确认收货（{source}）", "sourceCode"),
    RECEIPT_AUTO_AFTER_SIGNED("签收满 {days} 天自动确认收货"),
    RECEIPT_AUTO_AFTER_SHIPPED("发货满 {days} 天自动确认收货"),
    ORDER_STATUS_INTERVENED("人工干预（{from} → {to}）：{remark}"),

    // 售后
    AFTER_SALE_APPLIED("已申请售后"),
    AFTER_SALE_APPLIED_TO_PLATFORM("已申请售后，由平台直接处理"),
    AFTER_SALE_APPLIED_UNPREPARED("未备货，申请后直接发起原路退款"),
    REFUND_STARTED_UNPREPARED("未备货，买家申请原路退款"),
    AFTER_SALE_WITHDRAWN("用户撤销申请"),
    AFTER_SALE_ESCALATED("已申请平台介入：{appeal}"),
    AFTER_SALE_AWAITING_RETURN("商家已同意，待买家寄回"),
    AFTER_SALE_APPROVED_LABELED("商家已同意，已出单待核实货物仍在店或签收后确认退款"),
    AFTER_SALE_APPROVED_IN_TRANSIT("商家已同意，货在途——签收后由商家确认退款"),
    REFUND_APPROVED("商家同意退款"),
    AFTER_SALE_REJECTED("商家驳回：{remark}"),
    RETURN_SHIPPED("买家已寄回：{waybillNo}"),
    RETURN_RECEIVED("商家已收到退货"),
    RETURN_EXPIRED("超过寄回时限仍未寄出，本次申请已关闭 —— 可重新申请"),
    REFUND_CONFIRMED("商家确认退款"),
    REFUND_CONFIRMED_AS_EXCEPTION("商家核实货物后例外确认退款：{reason}"),
    REMINDED_CONFIRM_REFUND("买家已签收，待商家确认退款"),
    REMINDED_MERCHANT_OVERDUE("商家超时未处理，已提醒商家；买家可申请平台介入"),
    REMINDED_RETURN_UNCONFIRMED("退货已寄回，商家超时未确认收货，已提醒商家；买家可申请平台介入"),
    ARBITRATED_REFUND("平台裁决：支持退款。{verdict}"),
    ARBITRATED_CLOSED("平台裁决：维持商家决定。{verdict}"),

    // 退款
    SYSTEM_REFUND_GROUP_ENDED("付款时团已结束，自动退款"),
    SYSTEM_REFUND_BEFORE_CUT_OFF("买家在截单前取消了订单"),
    SYSTEM_REFUND_GROUP("{reason}"),
    SYSTEM_REFUND_PERIOD("{reason}"),
    REFUND_COMPENSATED_CLOSED("补收回退后人工关闭：{reason}"),
    REFUND_COMPENSATED_RETRIED("补收回退后人工重试：{reason}"),
    REFUND_RESTARTED("运营重新发起退款（原售后 {afterSaleNo}）：{reason}"),
    REFUND_ARRIVED("原路退款已确认到账"),
    REFUND_ARRIVAL_VERIFIED("退款到账已核验"),
    CASH_REFUNDED("现金已当面退回"),
    POINTS_REFUNDED("积分退款已确认"),
    ZERO_CASH_REFUND_SETTLED("零现金退款权益已结清"),
    REFUND_AND_BENEFITS_SETTLED("退款及权益已结清"),
    ORDER_CASH_FULLY_REFUNDED("子单现金已全额退回"),
    STORE_CASH_REFUNDED("CASH_REFUND"),
    STORE_TERMINAL_REFUNDED("TERMINAL_{kind}"),
    STORE_PAYMENT_REFUNDED("{source}_REFUND", "kind"),

    // 柜台单详情里现拼的几条，不落操作纪录
    SALE_CREATED("建立訂單"),
    SALE_PAID("收款成功"),
    SALE_PAYMENT_EXCEPTION("異常收款"),
    SALE_EXCEPTION_RETURNED("退回異常收款"),
    SALE_REFUNDED("退款成功");

    private static final Pattern PARAM = Pattern.compile("\\{(\\w+)}");

    private final String template;
    private final List<String> params;

    /** @param extra 不出现在文字里、只给端上用的参数 */
    OrderLogAction(String template, String... extra) {
        this.template = template;
        List<String> names = new ArrayList<>();
        if (template != null) {
            Matcher m = Pattern.compile("\\{(\\w+)}").matcher(template);
            while (m.find()) names.add(m.group(1));
        }
        names.addAll(List.of(extra));
        this.params = List.copyOf(names);
    }

    /** 中文原文的模板；不写文字的操作为空 */
    public String template() {
        return template;
    }

    /** 参数名，先是文字里出现的，按出现顺序，再是只给端上用的 */
    public List<String> params() {
        return params;
    }

    /** @param values 与 {@link #params()} 一一对应 */
    public StatusNote note(Object... values) {
        if (values.length != params.size()) {
            throw new IllegalArgumentException(name() + " 要 " + params + "，给了 " + values.length + " 个");
        }
        var given = new LinkedHashMap<String, String>();
        var text = new LinkedHashMap<String, String>();
        for (int i = 0; i < values.length; i++) {
            String value = values[i] == null ? null : String.valueOf(values[i]);
            text.put(params.get(i), String.valueOf(value));
            if (value != null) given.put(params.get(i), value);
        }
        String label = template == null ? null
                : PARAM.matcher(template).replaceAll(m -> Matcher.quoteReplacement(text.get(m.group(1))));
        return new StatusNote(this, label, Collections.unmodifiableMap(given));
    }
}
