package ai.neargo.shop.pay.biz;

import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService;
import java.util.List;

/**
 * 支付域 PayBizFacade 的线上视图类型（只剩类型，实现在独立支付服务 near-pay）。
 * 主应用不再内嵌支付域，这里保留同名同包，契约接口与调用方的 import 不用改。
 */
public final class PayBizFacade {

    private PayBizFacade() {
    }

    /**
     * @param checkoutUrl 顾客扫的链接（前端据此出二维码）；令牌明文只在这一次响应里
     * @param amountMinor / currency / subject / storeName 端上画付款卡片用，不必再查一次（TDD-门店收银台与付款链接 L1）
     */
    public record CollectView(String payOrderNo, String token, long expireAt, String checkoutUrl, Long amountMinor,
                              String currency, String subject, String storeName) {
    }

    /**
     * @param url          顾客扫的链接（前端据此出二维码）
     * @param storeCodeUrl 整店码的立牌链接 {@code /h5/s/{门店代码}}（独立部署由 near-pay 给出；内嵌部署没有门店代码，恒为 null）
     */
    public record QrView(String qrCode, String kind, String tableRef, String currency, long singleLimitMinor,
                         long dailyLimitMinor, String status, String url, String storeCodeUrl) {
    }

    /**
     * @param pendingReason 处理中的子原因：{@code MANUAL_CONFIRM} 自动补查已停、待人工确认（扫码篇 AS-15 / Q4）；其余为空
     * @param failCode      失败时渠道给的原因码（如 {@code REFUND:1163}）；其余为空
     * @param storeOrderNo  所属门店订单号，由商城补；没挂门店订单的为空
     * @param payOrderNo    被退的支付单号。支付服务现在只给数字 id，由商城按门店订单补；没挂门店订单的为空
     */
    public record RefundView(String payRefundNo, Long payOrderId, long amountMinor, String currency, String status,
                             String reason, String requestedBy, Long createdAt, Long succeededAt, String pendingReason,
                             String failCode, String storeOrderNo, String payOrderNo) {
        public RefundView from(String order, String payment) {
            return new RefundView(payRefundNo, payOrderId, amountMinor, currency, status, reason, requestedBy, createdAt,
                    succeededAt, pendingReason, failCode, order, payment);
        }
    }

    // ---- 业务单收款汇总（TDD-业务单收款汇总）：收款域只给原始行，加减由宿主做 ----

    /** @param status 储值消费行状态：COMMITTED 计入；REVERSED / PARTIAL_REVERSED 等不计 */
    public record StoredValueReceipt(String usageNo, String status, String currency, long amountMinor, Long occurredAt) {
    }

    public record BizReceipts(List<MerchantCollectLinkQueryService.BizLink> links,
                              List<StoredValueReceipt> storedValue) {
    }

    // ---- 「收款」Tab：本店支付订单（TDD-B端收款订单与商城接口对齐 P1） ----

    /** 列表的查询条件（日期用 {@code yyyy-MM-dd} 字符串收，便于两种部署形态原样转发） */
    public record PaymentQuery(String from, String to, List<String> sources, List<String> channels, List<String> statuses,
                               Long amountMin, Long amountMax, String q, String cursor, Integer size,
                               List<String> payEntryGroups, List<String> payStates) {
        /** 订单改造 Q2 之前的十个参数（不带入口分组和付款状态；near-pay 旧版收到这两个字段会忽略） */
        public PaymentQuery(String from, String to, List<String> sources, List<String> channels, List<String> statuses,
                            Long amountMin, Long amountMax, String q, String cursor, Integer size) {
            this(from, to, sources, channels, statuses, amountMin, amountMax, q, cursor, size, null, null);
        }
    }
}
