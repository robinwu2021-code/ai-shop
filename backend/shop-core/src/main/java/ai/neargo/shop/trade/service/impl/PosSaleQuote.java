package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Allocation;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Quote;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.QuoteLine;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Kind;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Status;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import java.util.List;

/**
 * 一张门店订单的报价：头、每行、每一笔优惠（TDD-试算与报价统一 §6.1）。按报价建的单写在收银员确认的那张下面，
 * 不另起一张；没带报价号的旧建单自己补一张头。
 */
final class PosSaleQuote {

    record Share(int lineIndex, int step, String applyNo, String activityNo, String version, long basis,
                 long discount) {}

    private PosSaleQuote() {}

    /**
     * @param quoted 按哪张报价建的；旧建单为空
     * @param step   摊到行的步长，与订单行实付的摊法相同
     */
    static void record(PosActivitySaleMapper facts, OrdSubOrder order, String memberNo, int schemaVersion,
                       List<OrdItem> lines, List<Share> shares, long[] activityTotals, long couponMinor, Quoted quoted,
                       long step) {
        String tenant = order.getTenantNo();
        String subNo = order.getStoreOrderNo();
        // 对外单号（订单改造 K3：单店零售单就是门店订单号）
        String orderNo = order.getStoreOrderNo();
        String quoteNo;
        if (quoted == null) {
            quoteNo = insertHead(facts, order, memberNo, schemaVersion, shares, couponMinor);
        } else {
            quoteNo = quoted.quoteNo();
            requireLinked(facts.recordFacts(tenant, quoteNo, memberNo));
        }
        // 订单行只存了实付，活动之后减的是券与人工优惠两项之和：券按它摊开，余下的是人工优惠
        long[] afterActivity = new long[lines.size()];
        for (int i = 0; i < afterActivity.length; i++) {
            afterActivity[i] = lines.get(i).getAmount() - activityTotals[i] - lines.get(i).getPaidShareMinor();
        }
        long[] coupons = LineShares.allocate(couponMinor, afterActivity, step);
        int couponStep = shares.stream().mapToInt(Share::step).max().orElse(-1) + 1;
        String[] quoteLineNos = new String[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            String sourceLineNo = BizKey.next("OL");
            String quoteLineNo = BizKey.next("QL");
            var item = lines.get(i);
            long manual = afterActivity[i] - coupons[i];
            requireLinked(facts.linkLine(tenant, subNo, item.getId(), sourceLineNo));
            facts.insertQuoteLine(new QuoteLine(tenant, quoteNo, quoteLineNo, sourceLineNo,
                    CheckoutDigests.hash(sourceLineNo), i, item.getGoodsNo(), item.getSkuNo(), item.getTitle(),
                    item.getTaxClass(), item.getQty(), item.getPrice(), item.getAmount(), activityTotals[i],
                    coupons[i], manual, item.getPaidShareMinor()));
            quoteLineNos[i] = quoteLineNo;
            long basis = item.getAmount() - activityTotals[i];
            if (coupons[i] > 0) {
                facts.insertAllocation(new Allocation(tenant, BizKey.next("QA"), quoteNo, quoteLineNo, orderNo, subNo,
                        Kind.COUPON, Status.APPLIED, couponStep, quoted.couponNo(), quoted.couponNo(), null, null, basis,
                        coupons[i], order.getCurrency(), order.getUserNo()));
            }
            if (manual > 0) {
                facts.insertAllocation(new Allocation(tenant, BizKey.next("QA"), quoteNo, quoteLineNo, orderNo, subNo,
                        Kind.MANUAL, null, couponStep + 1, null, null, null, null, basis - coupons[i], manual,
                        order.getCurrency(), order.getUserNo()));
            }
        }
        for (var share : shares) {
            facts.insertAllocation(new Allocation(tenant, BizKey.next("QA"), quoteNo, quoteLineNos[share.lineIndex()],
                    orderNo, subNo, Kind.ACTIVITY, Status.APPLIED, share.step(), share.applyNo(), share.activityNo(),
                    ruleVersion(share.version()), share.version(), share.basis(), share.discount(), order.getCurrency(),
                    order.getUserNo()));
        }
        requireLinked(facts.linkQuote(tenant, subNo, orderNo, quoteNo));
    }

    private static String insertHead(PosActivitySaleMapper facts, OrdSubOrder order, String memberNo, int schemaVersion,
                                     List<Share> shares, long couponMinor) {
        String quoteNo = BizKey.next("PQ");
        String orderNo = order.getStoreOrderNo();
        long activity = shares.stream().mapToLong(Share::discount).reduce(0, Math::addExact);
        facts.insertQuote(new Quote(order.getTenantNo(), quoteNo, orderNo, orderNo, order.getEntityNo(),
                order.getStoreNo(), order.getCaller(), order.getUserNo(), memberNo, schemaVersion, order.getCurrency(),
                order.getGoodsAmount(), activity, couponMinor,
                Math.subtractExact(order.getDiscountAmount(), activity + couponMinor), order.getPayAmount()));
        return quoteNo;
    }

    static void requireLinked(int affected) {
        if (affected != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static String ruleVersion(String version) {
        // Legacy activities emit a SHA-256 hex digest; preserve the full value in allocation evidence.
        return version == null || version.length() <= 32 ? version : version.substring(0, 32);
    }
}
