package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 一次线上提交算出来的价：顾客看到的几个数，加上每一笔优惠来自哪里（TDD-试算与报价统一 §6.8）。 */
record OnlinePrice(String currency, List<Store> stores) {

    /** @param activityNo 整单活动；没用为空 */
    record Store(String storeNo, long goodsMinor, long freightMinor, long discountMinor, String activityNo,
                 long activityMinor, long couponMinor, List<Line> lines) {
        long payable() {
            return goodsMinor + freightMinor - discountMinor;
        }
    }

    /** @param itemActivityNo 减在这一行的特价；没用为空 */
    record Line(String skuNo, int quantity, long paidMinor, String itemActivityNo, long itemMinor, String giftActivityNo,
                int gifts) {}

    /** 哪里不一样。{@code skuNo} 为空是整店的；{@code before}、{@code after} 带着活动号，好归因 */
    record Difference(String storeNo, String skuNo, String what, String before, String after) {}

    /**
     * 金额摘要：预览给顾客，建单时带回来核对。只含顾客看得到的钱，不含用了哪个活动。
     */
    String digest() {
        return CheckoutDigests.hash(currency + stores.stream().map(s -> "|" + s.storeNo() + ":" + s.goodsMinor() + "+"
                + s.freightMinor() + "-" + s.discountMinor() + s.lines().stream()
                        .map(l -> l.skuNo() + "*" + l.quantity() + "=" + l.paidMinor())
                        .collect(Collectors.joining(",", "[", "]"))).collect(Collectors.joining()));
    }

    /** 同一份请求按另一种算法得到的价与这一份差在哪。两份的门店与行同序 */
    List<Difference> differences(OnlinePrice other) {
        var out = new ArrayList<Difference>();
        if (!Objects.equals(currency, other.currency)) out.add(new Difference(null, null, "currency", currency, other.currency));
        for (int s = 0; s < stores.size(); s++) {
            var before = stores.get(s);
            var after = other.stores.get(s);
            String store = before.storeNo();
            add(out, store, null, "payable", String.valueOf(before.payable()), String.valueOf(after.payable()));
            add(out, store, null, "freight", String.valueOf(before.freightMinor()), String.valueOf(after.freightMinor()));
            add(out, store, null, "orderActivity", benefit(before.activityNo(), before.activityMinor()),
                    benefit(after.activityNo(), after.activityMinor()));
            add(out, store, null, "coupon", String.valueOf(before.couponMinor()), String.valueOf(after.couponMinor()));
            for (int i = 0; i < before.lines().size(); i++) {
                var x = before.lines().get(i);
                var y = after.lines().get(i);
                add(out, store, x.skuNo(), "paid", String.valueOf(x.paidMinor()), String.valueOf(y.paidMinor()));
                add(out, store, x.skuNo(), "itemActivity", benefit(x.itemActivityNo(), x.itemMinor()),
                        benefit(y.itemActivityNo(), y.itemMinor()));
                add(out, store, x.skuNo(), "gift", benefit(x.giftActivityNo(), x.gifts()), benefit(y.giftActivityNo(), y.gifts()));
            }
        }
        return out;
    }

    private static void add(List<Difference> out, String storeNo, String skuNo, String what, String before, String after) {
        if (!before.equals(after)) out.add(new Difference(storeNo, skuNo, what, before, after));
    }

    private static String benefit(String no, long value) {
        return no == null ? "-" : no + "=" + value;
    }
}
