package ai.neargo.shop.merchantbridge;

import ai.neargo.shop.merchant.paysync.PayServiceApplicationStore;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.merchant.service.MerchantAccountService.Blocker;
import ai.neargo.shop.pay.client.PaySettleInternalApi;
import ai.neargo.shop.pay.client.PaySettleInternalApi.EntityFacts;
import ai.neargo.shop.pay.client.PaySettleInternalApi.Fact;
import ai.neargo.shop.pay.client.PaySettleInternalApi.UnsettledFacts;
import ai.neargo.shop.pay.client.PaySettleInternalApi.UnsettledReq;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 销户前问 near-pay：名下主体的收款、退款、结算是否都了结（TDD-商户App统一登录与账号 端点 7）。
 *
 * <p><b>只有 near-pay 明确说 {@code canClose=true} 才放行。</b>调用失败、超时、返回缺项一律拦下 ——
 * 销户后没人能登录，漏拦一次，钱就没人收了。
 */
@Component
public class MerchantPayUnsettledChecks {

    public static final String PAYMENT_IN_PROGRESS = "PAYMENT_IN_PROGRESS";
    public static final String REFUND_IN_PROGRESS = "REFUND_IN_PROGRESS";
    public static final String PLATFORM_FEE_DUE = "PLATFORM_FEE_DUE";
    public static final String PENDING_PAYOUT = "PENDING_PAYOUT";
    public static final String SETTLE_DIFFERENCE = "SETTLE_DIFFERENCE";
    /** near-pay 说不能销户，但原因是本系统还不认识的 */
    public static final String PAY_UNSETTLED = "PAY_UNSETTLED";
    /** 这次没查到结果 */
    public static final String PAY_CHECK_UNAVAILABLE = "PAY_CHECK_UNAVAILABLE";
    /** 本系统有开通或收款记录，near-pay 却没有这个商家 */
    public static final String PAY_ACCOUNT_UNVERIFIED = "PAY_ACCOUNT_UNVERIFIED";

    /** near-pay 的原因码 → 给商家看的原因。几个码说的是同一件事时并成一条 */
    private static final Map<String, String> REASONS = Map.ofEntries(
            Map.entry("PAYMENT_IN_PROGRESS", PAYMENT_IN_PROGRESS),
            Map.entry("REFUND_IN_PROGRESS", REFUND_IN_PROGRESS),
            Map.entry("RECEIVABLE_OPEN", PLATFORM_FEE_DUE),
            Map.entry("PLATFORM_FEE_UNBILLED", PLATFORM_FEE_DUE),
            Map.entry("ITEM_UNSETTLED", PENDING_PAYOUT),
            Map.entry("BILL_UNPAID", PENDING_PAYOUT),
            Map.entry("PAYOUT_IN_FLIGHT", PENDING_PAYOUT),
            Map.entry("PAYABLE_BALANCE", PENDING_PAYOUT),
            Map.entry("PAYMENT_NOT_CLEARED", PENDING_PAYOUT),
            Map.entry("REFUND_NOT_CLEARED", PENDING_PAYOUT),
            Map.entry("DIFFERENCE_OPEN", SETTLE_DIFFERENCE));

    private static final Logger log = LoggerFactory.getLogger(MerchantPayUnsettledChecks.class);

    private final PaySettleInternalApi settle;
    private final StoreSyncProperties source;
    private final PayServiceApplicationStore applications;
    private final OpenOrderPort orders;

    public MerchantPayUnsettledChecks(PaySettleInternalApi settle, StoreSyncProperties source,
                                      PayServiceApplicationStore applications, OpenOrderPort orders) {
        this.settle = settle;
        this.source = source;
        this.applications = applications;
        this.orders = orders;
    }

    public List<Blocker> blockers(List<String> entityNos) {
        Map<String, EntityFacts> facts = new LinkedHashMap<>();
        for (int i = 0; i < entityNos.size(); i += PaySettleInternalApi.MAX_ENTITIES) {
            List<String> part = entityNos.subList(i, Math.min(entityNos.size(), i + PaySettleInternalApi.MAX_ENTITIES));
            List<EntityFacts> items = query(part);
            if (items == null) return List.of(new Blocker(PAY_CHECK_UNAVAILABLE, 1, List.of()));
            for (EntityFacts item : items) facts.put(item.entityNo(), item);
        }
        Map<String, Integer> byCode = new LinkedHashMap<>();
        int unanswered = 0;
        int unverified = 0;
        for (String entityNo : entityNos) {
            EntityFacts f = facts.get(entityNo);
            if (f != null && PaySettleInternalApi.NOT_FOUND.equals(f.status())) {
                if (usedPay(entityNo)) {
                    log.warn("[deregister] 主体 {} 开通过收款，near-pay 却没有对应商家", entityNo);
                    unverified++;
                }
            } else if (f == null || !PaySettleInternalApi.FOUND.equals(f.status()) || f.canClose() == null
                    || f.blockers() == null || (f.canClose() && !f.blockers().isEmpty())) {
                log.warn("[deregister] near-pay 未结事实不完整，主体 {}：{}", entityNo, f);
                unanswered++;
            } else if (!f.canClose()) {
                if (f.blockers().isEmpty()) byCode.merge(PAY_UNSETTLED, 1, Integer::sum);
                for (Fact b : f.blockers()) byCode.merge(String.valueOf(b.code()), Math.max(1, b.count()), Integer::sum);
            }
        }
        // 并成一条的几个码会数到同一笔钱，取最大的那个数，不相加
        Map<String, Integer> byReason = new LinkedHashMap<>();
        byCode.forEach((code, n) -> byReason.merge(REASONS.getOrDefault(code, PAY_UNSETTLED), n, Math::max));
        List<Blocker> out = new ArrayList<>();
        byReason.forEach((reason, n) -> out.add(new Blocker(reason, n, List.of())));
        if (unverified > 0) out.add(new Blocker(PAY_ACCOUNT_UNVERIFIED, unverified, List.of()));
        if (unanswered > 0) out.add(new Blocker(PAY_CHECK_UNAVAILABLE, unanswered, List.of()));
        return out;
    }

    /** 查不到结果时返回 null */
    private List<EntityFacts> query(List<String> entityNos) {
        try {
            PortResult<UnsettledFacts> r = ServiceCalls.call(ServiceName.PAY,
                    () -> settle.unsettledFacts(new UnsettledReq(source.sourceScope(), entityNos)));
            if (r != null && r.errorCode() == null && r.value() != null && r.value().items() != null) {
                return r.value().items();
            }
            log.warn("[deregister] near-pay 拒绝了未结事实查询：{}", r == null ? "空应答" : r.errorCode());
        } catch (RuntimeException e) {
            log.warn("[deregister] near-pay 未结事实查询失败：{}", e.toString());
        }
        return null;
    }

    /** 本系统的证据：提交过开通申请，或收过走支付系统的钱 */
    private boolean usedPay(String entityNo) {
        return applications.applied(entityNo) || orders.collectedThroughPay(entityNo);
    }
}
