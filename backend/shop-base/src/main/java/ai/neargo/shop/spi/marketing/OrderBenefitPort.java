package ai.neargo.shop.spi.marketing;

import java.util.List;

/**
 * 交易 → 会员营销：一张门店订单能用哪些优惠、占用、放回（TDD-试算与报价统一 §5.2、§6.4）。
 *
 * <p>单品优惠 → 整单活动 → 券，先后与取舍都在会员营销一侧；零售只给行、顾客、门店与收银员的选择，
 * 不判门槛、不判受众、不排先后。顾客由调用方给，实现不读当前登录号。
 *
 * <p>柜台单与行业门店单走这里。线上下单还用 {@link CampaignPort}、{@link CouponPort}，第 5 步换过来。
 */
public interface OrderBenefitPort {

    /** 按算的先后排列 */
    enum Kind {
        ITEM_ACTIVITY, ORDER_ACTIVITY, COUPON;

        public boolean activity() {
            return this != COUPON;
        }
    }

    enum Funder { MERCHANT, PLATFORM }

    /** 活动怎么选：自动带出本店进行中的、只用点名的、不用 */
    enum ActivityMode { AUTO, EXPLICIT, NONE }

    /**
     * 这一单的顾客与货
     *
     * @param userNo   顾客；散客为空
     * @param currency 每项减额向下取到这个币种收得到的最小一笔。实现自己问 {@code CashSteps}，不另传步长：两个值一起传就可能对不上
     */
    record Cart(String tenantNo, String entityNo, String storeNo, String userNo, String currency, List<Line> lines) {}

    /**
     * @param goodsNo     自订行、查不到的货号为空串：不参与按商品的活动
     * @param amountMinor 这一行的成交金额；不必除得尽件数
     * @param listPriced  金额是标价 × 件数，没有人改过价。限时特价是价签上的价，这样的行不论活动怎么选都给；
     *                    其余的行（手输的、行业自己定价的）只在自动带出或点名时算
     * @param repriced    店员改过这一行的价：改后的价就是成交价，不再给单品优惠；整单活动与券照算（§9 Q10）。
     *                    行业自己定的价不是店员改价，不要标。与 {@code listPriced} 不会同时为真
     */
    record Line(String goodsNo, String categoryNo, int quantity, long amountMinor, boolean listPriced,
            boolean repriced) {
        public Line(String goodsNo, String categoryNo, int quantity, long amountMinor, boolean listPriced) {
            this(goodsNo, categoryNo, quantity, amountMinor, listPriced, false);
        }

        public Line(String goodsNo, String categoryNo, int quantity, long amountMinor) {
            this(goodsNo, categoryNo, quantity, amountMinor, false);
        }
    }

    /** @param couponNo 顾客手里那一张的号；不用券为空 */
    record Choice(ActivityMode activityMode, List<String> activityNos, String couponNo) {}

    /** @param unused 自动带出、能用但与已生效的活动不同用的活动号 */
    record Result(List<Applied> applied, List<String> unused) {}

    /**
     * 用上的一项
     *
     * @param benefitNo 活动号、券号
     * @param versionNo 按哪一版规则算的。券为空：规则在发券时已经定在那一张上，券号就说明了是哪一版
     * @param lineMinor 每行减多少，与 {@link Cart#lines} 一一对应，合计等于 {@code amountMinor}
     */
    record Applied(Kind kind, String benefitNo, String name, Funder funder, String versionNo, long amountMinor,
                   List<Long> lineMinor) {}

    /**
     * 建单时要占的一项，金额是试算给的
     *
     * @param lines 单品活动试算时减在哪几行（从 0 数）：同一行够得上几个单品活动时只给一个，占用要按当时分到的行重算。
     *              空 = 没有记（整单活动、券、没走报价的旧建单），按够得上的行算
     */
    record Pick(boolean coupon, String benefitNo, long amountMinor, List<Integer> lines) {
        public static Pick activity(String activityNo, long amountMinor) {
            return activity(activityNo, amountMinor, null);
        }

        public static Pick activity(String activityNo, long amountMinor, List<Integer> lines) {
            return new Pick(false, activityNo, amountMinor, lines);
        }

        public static Pick coupon(String couponNo, long amountMinor) {
            return new Pick(true, couponNo, amountMinor, null);
        }
    }

    /**
     * 占住的一项
     *
     * @param useNo      使用记录号；券就是券号
     * @param basisMinor 每行按多少摊的
     * @param lineMinor  每行减多少，合计等于占的金额
     */
    record Occupied(Kind kind, String benefitNo, String useNo, String versionNo, List<Long> basisMinor,
                    List<Long> lineMinor) {}

    /**
     * 能减多少。只读：不加锁、不占名额、不占券。
     *
     * @return 按算的先后排列
     * @throws ai.neargo.shop.common.BizException 点名的活动或券用不上；带了券却没有顾客。
     *         活动用不上时 {@code data} 带每一个的原因，取值见 {@link ActivityRefusal.Reason}
     */
    Result evaluate(Cart cart, Choice choice);

    /**
     * 占用。在建单的事务里调，订单要已经写进去：事务没提交成，占用会放开。
     * 活动按现在的规则重算一遍，与 {@code amountMinor} 差一分就拒绝，{@code data} 同 {@link #evaluate}。
     *
     * @param picks 次序不限，至多一张券
     * @return 按执行的先后：单品活动、整单活动、券
     */
    List<Occupied> occupy(String storeOrderNo, Cart cart, List<Pick> picks);

    /** 放回这一单占的活动名额与预算；重复调用只放一次。放回自己提交，单取消成了（交易事务提交之后）再调 */
    void releaseActivities(String storeOrderNo);

    /** 放回这一单占的券；重复调用只放一次。同样在交易事务提交之后调 */
    void releaseCoupon(String storeOrderNo);

    /** 整单退完：两样都放回 */
    default void release(String storeOrderNo) {
        releaseActivities(storeOrderNo);
        releaseCoupon(storeOrderNo);
    }
}
