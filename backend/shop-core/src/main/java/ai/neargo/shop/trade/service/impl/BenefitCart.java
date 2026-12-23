package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.spi.marketing.PosActivityPort;
import java.util.ArrayList;
import java.util.List;

/**
 * 订单行翻成活动求值用的购物车（TDD-行业结账用活动和券 §2.2），试算与建单占名额共用，两边看到的商品额才一样。
 *
 * <p>活动只认「单价 × 件数」。行业行（餐饮退菜后）的金额常常除不尽件数，直接取整单价会让求值的商品额少几分，
 * 与订单上的商品额对不上，占名额时就会被拒。除不尽的行拆成两段：一部分按取整单价，其余每件多一个最小单位；
 * 求值得到的权重再按行合回来。零售行都除得尽，一行就是一段。
 */
record BenefitCart(List<Item> items) {

    /** @param goodsNo 自订行、查不到的货号为空串：不参与任何按商品的活动 */
    record Item(String goodsNo, String categoryNo, int quantity, long amountMinor) {
        private long floorPrice() {
            return amountMinor / quantity;
        }

        /** 比取整单价多一个最小单位的件数 */
        private int dearer() {
            return (int) (amountMinor % quantity);
        }
    }

    /** 给活动看的行；{@code taken} 里已经减过的行整行让出（件数 0），与零售柜台同一规矩 */
    List<PosActivityPort.Line> lines(long[] taken) {
        var out = new ArrayList<PosActivityPort.Line>();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            int dearer = item.dearer();
            boolean yielded = taken[i] > 0;
            out.add(yielded ? new PosActivityPort.Line("", null, 0, 0) : new PosActivityPort.Line(item.goodsNo(),
                    item.categoryNo(), item.quantity() - dearer, item.floorPrice()));
            if (dearer > 0) {
                out.add(yielded ? new PosActivityPort.Line("", null, 0, 0) : new PosActivityPort.Line(item.goodsNo(),
                        item.categoryNo(), dearer, item.floorPrice() + 1));
            }
        }
        return out;
    }

    List<PosActivityPort.Line> lines() {
        return lines(new long[items.size()]);
    }

    /** 求值给的是逐段权重，合回逐行 */
    long[] weights(long[] pieces) {
        long[] out = new long[items.size()];
        int next = 0;
        for (int i = 0; i < out.length; i++) {
            out[i] = pieces[next++];
            if (items.get(i).dearer() > 0) out[i] = Math.addExact(out[i], pieces[next++]);
        }
        return out;
    }
}
