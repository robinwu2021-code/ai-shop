package ai.neargo.shop.trade.order.refund.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Objects;
import java.util.HashSet;
import java.math.BigInteger;

/** Phase one refunds the original child cash amount once, including its original freight and gift quantities. */
public final class BasicRefundPolicy {
    private BasicRefundPolicy() { }

    public static RefundPlan full(OrdSubOrder sub, List<OrdItem> items) {
        if (nz(sub.getPointsDeduct()) < 0 || nz(sub.getPointsDeductMinor()) < 0 || nz(sub.getPointsFeeMinor()) < 0) {
            throw BizException.of(ErrorCode.ORDER_POINTS_MANUAL_REQUIRED);
        }
        if (sub.getPayAmount() == null || sub.getPayAmount() < 0 || items.isEmpty()
                || nz(sub.getRefundedMinor()) != 0 || items.stream().anyMatch(i -> nz(i.getRefundedQty()) != 0
                        || nz(i.getRefundedMinor()) != 0)) {
            throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        }
        Map<Long, Long> shares = LineShares.of(sub, items);
        List<RefundLine> lines = items.stream().map(i -> new RefundLine(i.getId(), i.getQty(),
                shares.getOrDefault(i.getId(), 0L))).toList();
        long freight = sub.getPayAmount() - lines.stream().mapToLong(RefundLine::amountMinor).sum();
        if (freight < 0) {
            throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        }
        return new RefundPlan(sub.getStoreOrderNo(), lines, freight);
    }

    /**
     * Original first full path stays intact; partial/remainder requires complete immutable cash snapshots.
     *
     * @param step 这张单的币种收得到的最小一笔（{@code CashSteps}），下同
     */
    public static RefundPlan select(OrdSubOrder sub, List<OrdItem> items, List<RefundLine> requested, Long amount,
            long step) {
        return select(sub, items, requested, amount, step, ErrorCode.AFTERSALE_AMOUNT_INVALID);
    }

    /**
     * @param lineBlock {@code null} = 有优惠的单也能退一部分，只认行实付（优惠已经摊在里面）；
     *                  有值 = 有优惠的单要逐行对得上券额才行，对不上就报这个原因
     */
    public static RefundPlan select(OrdSubOrder sub, List<OrdItem> items, List<RefundLine> requested, Long amount,
            long step, ErrorCode lineBlock) {
        boolean untouched = nz(sub.getRefundedMinor()) == 0 && items.stream().allMatch(i ->
                nz(i.getRefundedQty()) == 0 && nz(i.getRefundedMinor()) == 0);
        if (untouched && (requested == null || requested.isEmpty()
                || exactWhole(items, requested))) {
            RefundPlan plan = full(sub, items);
            validateRequest(plan, requested, amount);
            return plan;
        }
        // Partial/remainder refunds only cover frozen, wholly unshipped original content.
        // Mixed fulfillment needs a separate quantity-to-issue proof before it can release holds safely.
        if (!OrdSubOrder.WAIT_FULFILL.equals(sub.getStatus())
                || items.stream().anyMatch(i -> !Integer.valueOf(0).equals(i.getShippedQty()))) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        boolean discounted = nz(sub.getDiscountAmount()) != 0 || nz(sub.getDiscountPlatform()) != 0 || nz(sub.getDiscountMerchant()) != 0;
        if (items.isEmpty() || sub.getPayAmount() == null || sub.getPayAmount() < 0) throw invalid();
        if ((discounted && lineBlock != null && !hasOriginalCoupon(sub, items)) || usedPoints(sub)) {
            throw lineBlock == null ? invalid() : BizException.of(lineBlock);
        }
        Map<Long, OrdItem> originals = new HashMap<>();
        long originalGoods = 0, refundedGoods = 0;
        for (OrdItem item : items) {
            if (item.getId() == null || item.getQty() == null || item.getQty() <= 0
                    || item.getPaidShareMinor() == null || item.getPaidShareMinor() < 0
                    || nz(item.getRefundedQty()) < 0 || nz(item.getRefundedQty()) > item.getQty()
                    || nz(item.getRefundedMinor()) != prefix(item.getPaidShareMinor(), nz(item.getRefundedQty()), item.getQty())
                    || originals.putIfAbsent(item.getId(), item) != null) throw invalid();
            originalGoods = Math.addExact(originalGoods, item.getPaidShareMinor());
            refundedGoods = Math.addExact(refundedGoods, nz(item.getRefundedMinor()));
        }
        long freight = nz(sub.getFreightAmount());
        // 台币部分退只退整元，订单上的已退额会比各行加起来少一点零头，那不是运费
        long refundedFreight = nz(sub.getRefundedMinor()) - refundedGoods;
        if (refundedFreight < 0) refundedFreight += refundedGoods % step;
        if (freight < 0 || Math.addExact(originalGoods, freight) != sub.getPayAmount()
                || refundedFreight < 0 || refundedFreight > freight) throw invalid();
        List<RefundLine> wanted = requested == null || requested.isEmpty() ? items.stream()
                .filter(i -> nz(i.getRefundedQty()) < i.getQty())
                .map(i -> new RefundLine(i.getId(), i.getQty() - (int) nz(i.getRefundedQty()), 0)).toList() : requested;
        var seen = new HashSet<Long>();
        var lines = new ArrayList<RefundLine>();
        for (RefundLine request : wanted) {
            OrdItem original = originals.get(request.itemId());
            if (original == null || !seen.add(request.itemId()) || request.qty() <= 0
                    || request.qty() > original.getQty() - nz(original.getRefundedQty())) throw invalid();
            long prior = nz(original.getRefundedQty());
            long cash = prefix(original.getPaidShareMinor(), prior + request.qty(), original.getQty())
                    - prefix(original.getPaidShareMinor(), prior, original.getQty());
            lines.add(new RefundLine(request.itemId(), request.qty(), cash));
        }
        if (lines.isEmpty()) throw invalid();
        boolean all = items.stream().filter(i -> nz(i.getRefundedQty()) < i.getQty()).allMatch(i -> lines.stream()
                .anyMatch(l -> l.itemId() == i.getId() && l.qty() == i.getQty() - nz(i.getRefundedQty())));
        RefundPlan plan = new RefundPlan(sub.getStoreOrderNo(), lines, all ? freight - refundedFreight : 0);
        if (amount != null && amount != plan.totalMinor()) throw invalid();
        return plan;
    }

    /**
     * 这份方案实际退多少现金。台币按整张订单「退前、退后」各自取整再相减，零头留给后面的行；
     * 剩下的一次退完时按订单余额退，一元不差。
     */
    public static long payable(OrdSubOrder sub, List<OrdItem> items, RefundPlan plan, long step) {
        if (step == 1) return plan.totalMinor();
        Map<Long, Integer> wanted = new HashMap<>();
        plan.lines().forEach(l -> wanted.put(l.itemId(), l.qty()));
        boolean last = items.stream()
                .allMatch(i -> nz(i.getRefundedQty()) + wanted.getOrDefault(i.getId(), 0) == i.getQty());
        if (last) return sub.getPayAmount() - nz(sub.getRefundedMinor());
        long before = items.stream().mapToLong(i -> nz(i.getRefundedMinor())).sum();
        return (before + plan.goodsMinor()) / step * step - before / step * step + plan.freightMinor();
    }

    public static boolean usedPoints(OrdSubOrder sub) {
        return nz(sub.getPointsDeduct()) != 0 || nz(sub.getPointsDeductMinor()) != 0 || nz(sub.getPointsFeeMinor()) != 0;
    }

    public static boolean hasOriginalCoupon(OrdSubOrder sub, List<OrdItem> items) {
        long discount = nz(sub.getDiscountAmount());
        if (nz(sub.getDiscountPlatform()) != 0 || nz(sub.getDiscountMerchant()) != discount) return false;
        if (discount <= 0) return false;
        long sum = 0;
        for (OrdItem item : items) {
            Long coupon = item.getCouponShareMinor();
            if (coupon == null || coupon < 0 || item.getAmount() == null || item.getPaidShareMinor() == null
                    || item.getAmount() - item.getPaidShareMinor() != coupon) return false;
            sum = Math.addExact(sum, coupon);
        }
        return sum == discount;
    }

    private static boolean exactWhole(List<OrdItem> items, List<RefundLine> requested) {
        Map<Long, Integer> quantities = new HashMap<>();
        for (RefundLine line : requested) if (quantities.putIfAbsent(line.itemId(), line.qty()) != null) return false;
        return quantities.size() == items.size() && items.stream().allMatch(i ->
                Objects.equals(quantities.get(i.getId()), i.getQty()));
    }

    public static void verify(OrdSubOrder sub, List<OrdItem> items, RefundPlan frozen, long step) {
        RefundPlan expected = select(sub, items, frozen.lines(), null, step);
        if (expected.freightMinor() != frozen.freightMinor() || !expected.lines().equals(frozen.lines())) throw invalid();
    }

    public static long prefix(long total, long qty, long originalQty) {
        if (total < 0 || qty < 0 || originalQty <= 0 || qty > originalQty) throw invalid();
        return BigInteger.valueOf(total).multiply(BigInteger.valueOf(qty))
                .divide(BigInteger.valueOf(originalQty)).longValueExact();
    }

    private static BizException invalid() { return BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID); }

    public static void requireFull(RefundPlan full, RefundPlan requested) {
        if (full.totalMinor() != requested.totalMinor() || !full.lines().equals(requested.lines())) {
            throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        }
    }

    public static void validateRequest(RefundPlan full, List<RefundLine> requested, Long amount) {
        if (amount != null && (amount <= 0 || amount != full.totalMinor())) {
            throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        }
        if (requested == null || requested.isEmpty()) {
            return;
        }
        Map<Long, Integer> actual = new HashMap<>();
        for (RefundLine line : requested) {
            if (actual.putIfAbsent(line.itemId(), line.qty()) != null) {
                throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
            }
        }
        if (actual.size() != full.lines().size() || full.lines().stream()
                .anyMatch(line -> !Integer.valueOf(line.qty()).equals(actual.get(line.itemId())))) {
            throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        }
    }

    /** A missing settlement bill is safe only when every frozen original monetary liability is known zero. */
    public static boolean zeroLiability(OrdSubOrder sub) {
        Number[] facts = {sub.getGoodsAmount(), sub.getFreightAmount(), sub.getPayAmount(),
                sub.getDiscountPlatform(), sub.getPointsDeductMinor(), sub.getPointsFeeMinor(),
                sub.getMerchantRecvMinor(), sub.getChannelFeeMinor(), sub.getCommissionMinor(), sub.getServiceFeeMinor()};
        for (Number fact : facts) {
            if (fact == null || fact.longValue() != 0) {
                return false;
            }
        }
        return true;
    }

    private static long nz(Number n) {
        return n == null ? 0 : n.longValue();
    }
}
