package ai.neargo.shop.trade.service.impl;

import static ai.neargo.shop.trade.service.impl.OnlineCheckout.PLATFORM_COUPON;
import static ai.neargo.shop.trade.service.impl.OnlineCheckout.SHOP_COUPON;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.trade.service.OrderService.CreateOrderCommand;
import java.util.Map;
import java.util.function.Function;

/** 线上下单要钉住的几种单；旧算法与新算法用同一批，金额各自钉。 */
enum OnlineSale {
    /** 单店，没有优惠 */
    SINGLE_STORE(c -> c.cart(null, null, null, "A*2", "B*1")),
    /** 同一主体两家店加另一主体一家：三张子单 */
    MULTI_STORE(c -> c.cart(null, null, null, "A*1", "D*1", "E*1")),
    /** A 限时特价 24.50 元 */
    LIMITED_PRICE(c -> {
        c.flash("A", 2450);
        return c.cart(null, null, null, "A*2", "B*1");
    }),
    /** C 买 2 送 1，买 6 件 */
    GIFT(c -> {
        c.gift("C", 2, 1);
        return c.cart(null, null, null, "C*6", "B*1");
    }),
    /** 赠品没货：不送，单照成 */
    GIFT_OUT_OF_STOCK(c -> {
        c.gift("C", 2, 1);
        c.giftsOutOfStock = true;
        return c.cart(null, null, null, "C*6", "B*1");
    }),
    /** 满 100 减 13.33 */
    CUT(c -> {
        c.cut("CUT", 10_000, 1333);
        return c.cart(null, null, null, "A*2", "B*1");
    }),
    /** 顾客说这家店不参加满减 */
    CUT_DECLINED(c -> {
        c.cut("CUT", 10_000, 1333);
        return c.cart(null, null, Map.of("S1", CampaignPort.CHOICE_NONE), "A*2", "B*1");
    }),
    /** 特价与满 80 减 13.33 同一单 */
    LIMITED_PRICE_AND_CUT(c -> {
        c.flash("A", 2450);
        c.cut("CUT", 8_000, 1333);
        return c.cart(null, null, null, "A*2", "B*1");
    }),
    /** 买赠与满 80 减 13.33 同一单 */
    GIFT_AND_CUT(c -> {
        c.gift("C", 2, 1);
        c.cut("CUT", 8_000, 1333);
        return c.cart(null, null, null, "C*6", "B*1");
    }),
    /** 满减的预算只剩 5 元 */
    CUT_BUDGET_LOW(c -> {
        c.cut("CUT", 10_000, 1333).setBudgetAmount(500L);
        return c.cart(null, null, null, "A*2", "B*1");
    }),
    /** 店铺 95 折券，跨本主体两家店，不减别家的 */
    SHOP_COUPON_PERCENT(c -> {
        c.coupons.put(SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.PERCENT, 9500, 5_000));
        return c.cart(SHOP_COUPON, null, null, "A*1", "B*1", "D*1", "E*1");
    }),
    /** 平台活动：报名的 A 满 50 减 9.99，平台出四成 */
    PLATFORM_ACTIVITY(c -> {
        c.platform(5_000, 999, 4_000, "A");
        return c.cart(null, null, null, "A*2", "B*1");
    }),
    /** 线下付款不参加平台活动 */
    PLATFORM_ACTIVITY_OFFLINE(c -> {
        c.platform(5_000, 999, 4_000, "A");
        return c.command(Fulfillments.MERCHANT_DELIVERY, PayModes.OFFLINE, null, null, null, "A*2", "B*1");
    }),
    /** 平台 10 元券，三家店一起分 */
    PLATFORM_COUPON_CASH(c -> {
        c.coupons.put(PLATFORM_COUPON, new OnlineCheckout.Coupon(null, PmtCoupon.CASH, 1000, 10_000));
        return c.cart(PLATFORM_COUPON, null, null, "A*1", "D*1", "E*1");
    }),
    /** 快递不满 100 元收 8 元 */
    FREIGHT(c -> c.command(Fulfillments.EXPRESS, null, null, null, null, "A*1", "B*1")),
    /** 按标价够免邮、按特价不够 */
    FREIGHT_AND_LIMITED_PRICE(c -> {
        c.flash("A", 2450);
        return c.command(Fulfillments.EXPRESS, null, null, null, null, "A*2", "B*1");
    }),
    /** 用积分：抵扣按券后的行金额算 */
    POINTS(c -> {
        c.acceptPoints();
        c.coupons.put(SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.PERCENT, 9500, 5_000));
        return c.cart(SHOP_COUPON, 100L, null, "A*2", "B*1");
    }),
    /** 开团：A 按团价 20 元，同单用券 */
    GROUP_PRICE(c -> {
        c.coupons.put(SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.CASH, 300, 0));
        return c.opening(SHOP_COUPON, "A*2");
    }),
    /** 三家店、特价、两档满减取多的、平台活动、店铺券都有 */
    EVERYTHING(c -> {
        c.flash("A", 2450);
        c.cut("CUT", 3_000, 500);
        c.cut("STORE2", 3_000, 777).setStoreNo("S2");
        c.platform(5_000, 999, 4_000, "B");
        c.coupons.put(SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.PERCENT, 9500, 5_000));
        return c.cart(SHOP_COUPON, null, null, "A*2", "B*2", "D*1", "E*1");
    });

    /** 摆好活动与券，返回要下的单 */
    final Function<OnlineCheckout, CreateOrderCommand> cart;

    OnlineSale(Function<OnlineCheckout, CreateOrderCommand> cart) {
        this.cart = cart;
    }
}
