package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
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
import java.util.Arrays;
import java.util.List;

/**
 * 一张门店订单的报价：头、每行、每一笔优惠（TDD-试算与报价统一 §6.1）。按报价建的单写在收银员确认的那张下面，
 * 不另起一张；没带报价号的旧建单自己补一张头。
 */
final class PosSaleQuote {

    private PosSaleQuote() {}

    /**
     * @param used   这张单占住的活动与券，按执行的先后；每行减多少由会员营销给
     * @param quoted 按哪张报价建的；旧建单为空
     * @param step   摊到行的步长，与订单行实付的摊法相同
     */
    static void record(PosActivitySaleMapper facts, OrdSubOrder order, String memberNo, int schemaVersion,
                       List<OrdItem> lines, List<Occupied> used, Quoted quoted, long step) {
        String tenant = order.getTenantNo();
        String subNo = order.getStoreOrderNo();
        // 对外单号（订单改造 K3：单店零售单就是门店订单号）
        String orderNo = order.getStoreOrderNo();
        String quoteNo;
        if (quoted == null) {
            quoteNo = insertHead(facts, order, memberNo, schemaVersion, used);
        } else {
            quoteNo = quoted.quoteNo();
            requireLinked(facts.recordFacts(tenant, quoteNo, memberNo));
        }
        long[] activityTotals = activityTotals(used, lines.size());
        // 活动之后减的是券与人工优惠两项之和：券的份额由会员营销给，余下的是人工优惠
        long[] afterActivity = new long[lines.size()];
        for (int i = 0; i < afterActivity.length; i++) {
            afterActivity[i] = lines.get(i).getAmount() - activityTotals[i] - lines.get(i).getPaidShareMinor();
        }
        long[] coupons = within(afterActivity, totals(used, lines.size(), false), step);
        int couponStep = (int) used.stream().filter(u -> u.kind().beforeCoupon()).count();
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
        for (int n = 0; n < used.size(); n++) {
            var activity = used.get(n);
            if (!activity.kind().beforeCoupon()) continue;
            boolean memberPrice = activity.kind() == OrderBenefitPort.Kind.MEMBER_PRICE;
            for (int i = 0; i < quoteLineNos.length; i++) {
                long off = activity.lineMinor().get(i);
                if (off == 0) continue;
                facts.insertAllocation(new Allocation(tenant, BizKey.next("QA"), quoteNo, quoteLineNos[i], orderNo, subNo,
                        memberPrice ? Kind.MEMBER_PRICE : Kind.ACTIVITY, memberPrice ? null : Status.APPLIED, n, activity.useNo(), activity.benefitNo(),
                        ruleVersion(activity.versionNo()), activity.versionNo(), activity.basisMinor().get(i), off,
                        order.getCurrency(), order.getUserNo()));
            }
        }
        requireLinked(facts.linkQuote(tenant, subNo, orderNo, quoteNo));
    }

    /** 每行被活动与会员价减掉多少 */
    static long[] activityTotals(List<Occupied> used, int lines) {
        return totals(used, lines, true);
    }

    private static long[] totals(List<Occupied> used, int lines, boolean beforeCoupon) {
        long[] out = new long[lines];
        for (var item : used) {
            if (item.kind().beforeCoupon() != beforeCoupon) continue;
            for (int i = 0; i < lines; i++) out[i] += item.lineMinor().get(i);
        }
        return out;
    }

    /**
     * 券的份额不超过这一行活动之后减掉的钱。券先摊、实付后摊，各自补余数，同时有人工优惠时偶尔有一行多出一个步长，
     * 会把那一行的人工优惠挤成负数；多出来的挪给还有余地的行，合计不变。没有人工优惠的单原样不动。
     */
    private static long[] within(long[] room, long[] coupons, long step) {
        long[] out = new long[room.length];
        long[] free = new long[room.length];
        long over = 0;
        for (int i = 0; i < room.length; i++) {
            out[i] = Math.min(coupons[i], room[i]);
            free[i] = room[i] - out[i];
            over += coupons[i] - out[i];
        }
        long[] moved = LineShares.allocate(over, free, step);
        for (int i = 0; i < room.length; i++) out[i] += moved[i];
        return out;
    }

    private static String insertHead(PosActivitySaleMapper facts, OrdSubOrder order, String memberNo, int schemaVersion,
                                     List<Occupied> used) {
        String quoteNo = BizKey.next("PQ");
        String orderNo = order.getStoreOrderNo();
        int lines = used.isEmpty() ? 0 : used.getFirst().lineMinor().size();
        long activity = Arrays.stream(totals(used, lines, true)).sum();
        long coupon = Arrays.stream(totals(used, lines, false)).sum();
        facts.insertQuote(new Quote(order.getTenantNo(), quoteNo, orderNo, orderNo, order.getEntityNo(),
                order.getStoreNo(), order.getCaller(), order.getUserNo(), memberNo, schemaVersion, order.getCurrency(),
                order.getGoodsAmount(), activity, coupon,
                Math.subtractExact(order.getDiscountAmount(), activity + coupon), order.getPayAmount()));
        return quoteNo;
    }

    static void requireLinked(int affected) {
        if (affected != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    static String ruleVersion(String version) {
        // Legacy activities emit a SHA-256 hex digest; preserve the full value in allocation evidence.
        return version == null || version.length() <= 32 ? version : version.substring(0, 32);
    }
}
