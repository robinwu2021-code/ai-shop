package ai.neargo.shop.promotion.port;

import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * 订单行翻成活动求值用的购物车（TDD-行业结账用活动和券 §2.2），试算与占名额共用，两边看到的商品额才一样。
 *
 * <p>活动只认「单价 × 件数」。行业行（餐饮退菜后）的金额常常除不尽件数，直接取整单价会让求值的商品额少几分，
 * 与订单上的商品额对不上，占名额时就会被拒。除不尽的行拆成两段：一部分按取整单价，其余每件多一个最小单位；
 * 求值得到的权重再按行合回来。零售行都除得尽，一行就是一段。
 */
record BenefitCart(List<OrderBenefitPort.Line> items) {

    /** 比取整单价多一个最小单位的件数 */
    private static int dearer(OrderBenefitPort.Line item) {
        return (int) (item.amountMinor() % item.quantity());
    }

    long[] amounts() {
        return items.stream().mapToLong(OrderBenefitPort.Line::amountMinor).toArray();
    }

    /** 券减在哪些行上：费用行不打折，记 0 */
    long[] couponable(long[] left) {
        long[] out = left.clone();
        for (int i = 0; i < out.length; i++) if (items.get(i).fee()) out[i] = 0;
        return out;
    }

    /** 给活动看的行；{@code taken} 里已经减过的行整行让出（件数 0） */
    List<OrderActivityService.Line> lines(long[] taken) {
        return only(i -> taken[i] <= 0);
    }

    /** 只给活动看这几行，其余整行让出 */
    List<OrderActivityService.Line> only(IntPredicate shown) {
        var out = new ArrayList<OrderActivityService.Line>();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            int dearer = dearer(item);
            long floorPrice = item.amountMinor() / item.quantity();
            boolean yielded = !shown.test(i);
            out.add(yielded ? new OrderActivityService.Line("", null, 0, 0) : new OrderActivityService.Line(item.goodsNo(),
                    item.categoryNo(), item.quantity() - dearer, floorPrice));
            if (dearer > 0) {
                out.add(yielded ? new OrderActivityService.Line("", null, 0, 0) : new OrderActivityService.Line(item.goodsNo(),
                        item.categoryNo(), dearer, floorPrice + 1));
            }
        }
        return out;
    }

    List<OrderActivityService.Line> lines() {
        return lines(new long[items.size()]);
    }

    /** 求值给的是逐段权重，合回逐行 */
    long[] weights(long[] pieces) {
        long[] out = new long[items.size()];
        int next = 0;
        for (int i = 0; i < out.length; i++) {
            out[i] = pieces[next++];
            if (dearer(items.get(i)) > 0) out[i] = Math.addExact(out[i], pieces[next++]);
        }
        return out;
    }
}
