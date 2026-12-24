package ai.neargo.shop.spi.marketing;

import java.util.List;
import java.util.Set;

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
        ITEM_ACTIVITY,
        /** 会员价：按权益等级对标价打折（§6.10）。每行与单品活动只取一项；没有名额，不占用 */
        MEMBER_PRICE,
        ORDER_ACTIVITY, COUPON;

        /** 在券之前减在行上的。报价的头与行只有活动、券、人工三列，会员价与活动记在同一列 */
        public boolean beforeCoupon() {
            return this != COUPON;
        }
    }

    enum Funder { MERCHANT, PLATFORM }

    /** 活动怎么选：自动带出本店进行中的、只用点名的、不用 */
    enum ActivityMode { AUTO, EXPLICIT, NONE }

    /**
     * 这一单的顾客与货
     *
     * @param userNo   顾客；散客、没有顾客账号的会员为空
     * @param memberNo 店员选的会员；没选、调用方不知道会员号时为空
     * @param currency 每项减额向下取到这个币种收得到的最小一笔。实现自己问 {@code CashSteps}，不另传步长：两个值一起传就可能对不上
     */
    record Cart(String tenantNo, String entityNo, String storeNo, String userNo, String currency, List<Line> lines,
                String memberNo) {
        public Cart(String tenantNo, String entityNo, String storeNo, String userNo, String currency, List<Line> lines) {
            this(tenantNo, entityNo, storeNo, userNo, currency, lines, null);
        }

        /** 选了会员，但他没有顾客账号：会员价照给，要认账号的活动和券用不了 */
        public boolean memberWithoutAccount() {
            return userNo == null && memberNo != null;
        }
    }

    /**
     * @param goodsNo     自订行、查不到的货号为空串：不参与按商品的活动
     * @param amountMinor 这一行的成交金额；不必除得尽件数
     * @param listPriced  金额是标价 × 件数，没有人改过价。限时特价是价签上的价，这样的行不论活动怎么选都给；
     *                    其余的行（手输的、行业自己定价的）只在自动带出或点名时算
     * @param repriced    店员改过这一行的价：改后的价就是成交价，不再给单品优惠；整单活动与券照算（§9 Q10）。
     *                    行业自己定的价不是店员改价，不要标。与 {@code listPriced} 不会同时为真
     * @param fee         费用行（餐饮的服务费）：不打折，不进券的基数，也不摊券
     */
    record Line(String goodsNo, String categoryNo, int quantity, long amountMinor, boolean listPriced,
            boolean repriced, boolean fee) {
        public Line(String goodsNo, String categoryNo, int quantity, long amountMinor, boolean listPriced,
                boolean repriced) {
            this(goodsNo, categoryNo, quantity, amountMinor, listPriced, repriced, false);
        }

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
     * @param benefitNo 活动号、券号；会员价是等级编码，{@code name} 是等级名，{@code versionNo} 是等级规则的版本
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
     * @param memberPrice 会员价；其余为空
     */
    record Pick(boolean coupon, String benefitNo, long amountMinor, List<Integer> lines, MemberPrice memberPrice) {
        public static Pick activity(String activityNo, long amountMinor) {
            return activity(activityNo, amountMinor, null);
        }

        public static Pick activity(String activityNo, long amountMinor, List<Integer> lines) {
            return new Pick(false, activityNo, amountMinor, lines, null);
        }

        public static Pick coupon(String couponNo, long amountMinor) {
            return new Pick(true, couponNo, amountMinor, null, null);
        }

        public static Pick memberPrice(MemberPrice price) {
            return new Pick(false, price.gradeCode(), price.amountMinor(), null, price);
        }
    }

    /** 试算给的会员价。建单照这份记，不重算：报价之后等级变了，仍按报价卖 */
    record MemberPrice(String gradeCode, String versionNo, List<Long> lineMinor) {
        public long amountMinor() {
            return lineMinor.stream().mapToLong(Long::longValue).sum();
        }
    }

    /**
     * 占住的一项
     *
     * @param useNo      使用记录号；券就是券号；会员价不占用，为空
     * @param basisMinor 每行按多少摊的
     * @param lineMinor  每行减多少，合计等于占的金额
     */
    record Occupied(Kind kind, String benefitNo, String useNo, String versionNo, List<Long> basisMinor,
                    List<Long> lineMinor) {}

    /**
     * 能减多少。只读：不加锁、不占名额、不占券。会员带、不带会员价各算一遍，取应收低的（§6.10）。
     *
     * @return 按算的先后排列
     * @throws ai.neargo.shop.common.BizException 点名的活动或券用不上；带了券却没有顾客。
     *         活动用不上时 {@code data} 带每一个的原因，取值见 {@link ActivityRefusal.Reason}
     */
    Result evaluate(Cart cart, Choice choice);

    /**
     * 这几个活动里，哪些非有顾客账号不可（限定了人群，或按人记次数）。报价前先拿掉，免得整张报价失败。
     *
     * @return 次序同 {@code activityNos}
     */
    default List<String> accountOnly(String tenantNo, List<String> activityNos) {
        return List.of();
    }

    /**
     * 占用。在建单的事务里调，订单要已经写进去：事务没提交成，占用会放开。
     * 活动按现在的规则重算一遍，与 {@code amountMinor} 差一分就拒绝，{@code data} 同 {@link #evaluate}。
     *
     * @param picks 次序不限，至多一张券
     * @return 按执行的先后：单品活动、会员价、整单活动、券
     */
    List<Occupied> occupy(String storeOrderNo, Cart cart, List<Pick> picks);

    /**
     * 放回这一单占的活动名额与预算；重复调用只放一次。放回自己提交，单取消成了（交易事务提交之后）再调。
     * 线上取消、关单沿用老做法，还在交易事务里调。
     *
     * @param storeOrderNo 占用时给的那个单号；线上单是支付单号
     */
    void releaseActivities(String storeOrderNo);

    /**
     * 线上一次提交了几家店，其中一家的单整单退完：只放回那一张单占的活动名额与预算；重复调用只放一次。
     * 没记是哪张门店单的旧记录不放，整笔都退完时用 {@link #releaseActivities(String)}。
     */
    void releaseActivities(String payGroupNo, String storeOrderNo);

    /** 放回这一单占的券；重复调用只放一次。单号与什么时候调同 {@link #releaseActivities} */
    void releaseCoupon(String storeOrderNo);

    /** 整单退完：两样都放回。活动放不回也照样放券，再把失败抛给调用方重来 */
    default void release(String storeOrderNo) {
        try {
            releaseActivities(storeOrderNo);
        } finally {
            releaseCoupon(storeOrderNo);
        }
    }

    // ------------------------------------------------------------------ 线上下单（TDD-试算与报价统一 §6.8）

    /**
     * 线上的一次提交。券可能跨店，所以几家店一起算；活动仍是各店算各店的。
     *
     * @param couponNo       整单至多一张；不用为空
     * @param platformFunded 收不收平台出资的活动。线下付款的单没有资金流可补，不收
     * @param listOptions    预览用：把每家店可选的整单活动、最省的组合一起带出来
     */
    record Checkout(String userNo, List<StoreCart> stores, String couponNo, boolean platformFunded, boolean listOptions) {}

    /**
     * @param settled       价已经定死的行（团价）：不参加单品优惠与整单活动，只参加券
     * @param orderActivity 顾客选的整单活动；空 = 取减得最多的，{@link CampaignPort#CHOICE_NONE} = 不用
     */
    record StoreCart(Cart cart, Set<Integer> settled, String orderActivity) {}

    /**
     * @param stores     与提交的几家店同序
     * @param coupon     没用券为空
     * @param suggestion 没要选项、或没有东西可选时为空
     */
    record CheckoutResult(List<StoreResult> stores, CouponResult coupon, Suggestion suggestion) {
        /** 赠品没货：照样成交，买赠整项不用。别的优惠不重算 */
        public CheckoutResult withoutGifts() {
            return new CheckoutResult(stores.stream().map(s -> new StoreResult(s.granted().stream()
                    .filter(g -> g.gifts().isEmpty()).toList(), s.couponMinor(), s.options())).toList(), coupon, suggestion);
        }
    }

    /**
     * @param couponMinor 券减在每行多少，与行同序
     * @param options     这家店可选的整单活动，减得多的在前
     */
    record StoreResult(List<Granted> granted, List<Long> couponMinor, List<Option> options) {}

    /**
     * 用上的一个活动。买赠的 {@code applied} 减额是 0，送的在 {@code gifts}。
     *
     * @param platformMinor 减额里平台出的部分
     * @param enrollmentNo  平台活动的报名号，其余为空
     * @param lines         拿哪几行算出来的（行序）；占用时还拿这几行
     */
    record Granted(Applied applied, long platformMinor, String enrollmentNo, List<Integer> lines, List<Gift> gifts) {}

    /** @param valueMinor 赠品按标价值多少，占活动的预算 */
    record Gift(int line, int quantity, long valueMinor) {}

    record Option(String activityNo, String name, long amountMinor) {}

    record CouponResult(String couponNo, String title, Funder funder, long amountMinor) {}

    /**
     * @param orderActivities 每家店用哪个整单活动，与店同序；没得选为空
     * @param discountMinor   这样选一共减多少，含单品优惠
     */
    record Suggestion(List<String> orderActivities, String couponNo, long discountMinor) {}

    /**
     * 只读求值。先后与取舍同 {@link #evaluate}：单品优惠一行至多一项、减过的行不参加整单活动、整单活动每店至多一个、最后是券。
     *
     * @throws ai.neargo.shop.common.BizException 选的活动不成立回 {@code ACTIVITY_CHOICE_UNAVAILABLE}，券用不上回
     *         {@code COUPON_NOT_APPLICABLE}
     */
    default CheckoutResult evaluateCheckout(Checkout checkout) {
        throw new UnsupportedOperationException();
    }

    /**
     * 占用一次提交里的全部优惠，要在建单事务里调。都记在合并付款单号下，取消、退券照旧按它放回。
     *
     * @param storeOrderNos 与几家店同序
     * @return 每家店占到的，先活动后券；次序同 {@code granted}
     */
    default List<List<Occupied>> occupyCheckout(String payGroupNo, List<String> storeOrderNos, Checkout checkout,
            CheckoutResult result) {
        throw new UnsupportedOperationException();
    }
}
