package ai.neargo.shop.promotion.dto;

import ai.neargo.shop.common.promotion.CouponCalculation;
import jakarta.validation.constraints.Pattern;
import java.util.List;

/** 券的 B 端视图与入参（P4）。 */
public final class CouponVOs {

    private CouponVOs() {
    }

    /**
     * 建券 / 改券。
     *
     * @param couponNo   空 = 新建；非空 = 改这一张
     * @param scopeRefs  {@code scopeType} 为 STORE/CATEGORY/GOODS 时的号列表
     * @param totalCount 发行量。<b>只有定向发放允许留空</b>（不限）——
     *                   领券中心的券不限量等于把敞口交给运气
     */
    public record CouponSaveCmd(String couponNo, String title,
                                @Pattern(regexp = "|CASH|PERCENT|GIFT|FREE_SHIP") String benefitMode,
                                Long benefitValue, Long benefitCapMinor, String benefitRef,
                                Long minAmountMinor, Integer minQty,
                                @Pattern(regexp = "|ALL|STORE|CATEGORY|GOODS") String scopeType,
                                List<String> scopeRefs, String scopeDesc,
                                @Pattern(regexp = "|ABSOLUTE|RELATIVE") String validityMode,
                                Long startAt, Long endAt, Integer validDays,
                                @Pattern(regexp = "|CENTER|TARGETED|ACTIVITY") String issueMode,
                                @Pattern(regexp = "|ORDER|STORE_CODE") String redeemMode, Integer timesTotal,
                                Integer totalCount, Integer perUserLimit, Long budgetMinor) {
    }

    /**
     * @param maxExposureMinor 最大敞口，发券版本累计的已发敞口加上剩余发行量按当前单张最大优惠的敞口。
     *                         <b>建券页要显示它</b> —— 商家填「1000 张 × 20 元」时
     *                         心里想的是「发 1000 张」，不是「最多赔两万」
     * @param usedTimes  已核销次数（下单抵扣与到店核销都算，已回退的不算）。次卡按次、其余一张一次
     * @param spentMinor 已支出（分）：核销时实际减掉的钱之和，已回退的不算
     */
    public record CouponVO(String couponNo, String title, String benefitMode, Long benefitValue,
                           Long benefitCapMinor, String benefitRef,
                           Long minAmountMinor, Integer minQty,
                           String scopeType, List<String> scopeRefs, String scopeDesc,
                           String validityMode, Long startAt, Long endAt, Integer validDays,
                           String issueMode, String redeemMode, Integer timesTotal,
                           Integer totalCount, Integer receivedCount, Integer perUserLimit,
                           Long budgetMinor, Long maxExposureMinor, String status,
                           int usedTimes, long spentMinor, String documentNo) {
    public CouponVO(String couponNo, String title, String benefitMode, Long benefitValue, Long benefitCapMinor, String benefitRef, Long minAmountMinor, Integer minQty, String scopeType, List<String> scopeRefs, String scopeDesc, String validityMode, Long startAt, Long endAt, Integer validDays, String issueMode, String redeemMode, Integer timesTotal, Integer totalCount, Integer receivedCount, Integer perUserLimit, Long budgetMinor, Long maxExposureMinor, String status, int usedTimes, long spentMinor) {
        this(couponNo, title, benefitMode, benefitValue, benefitCapMinor, benefitRef, minAmountMinor, minQty, scopeType, scopeRefs, scopeDesc, validityMode, startAt, endAt, validDays, issueMode, redeemMode, timesTotal, totalCount, receivedCount, perUserLimit, budgetMinor, maxExposureMinor, status, usedTimes, spentMinor, null);
    }
    public CouponVO withDocumentNo(String number) {
        return new CouponVO(couponNo, title, benefitMode, benefitValue, benefitCapMinor, benefitRef, minAmountMinor, minQty, scopeType, scopeRefs, scopeDesc, validityMode, startAt, endAt, validDays, issueMode, redeemMode, timesTotal, totalCount, receivedCount, perUserLimit, budgetMinor, maxExposureMinor, status, usedTimes, spentMinor, number);
    }

    }

    /**
     * 买家券包里的一张（C 端，P6）。
     *
     * @param redeemCode 到店出示的码。<b>只有 {@code STORE_CODE} 券有</b> ——
     *                   下单抵扣的券没有码，给它显示一个码会让顾客拿着手机去店里问
     * @param remaining  次卡还剩几次。一次性券是 1 或 0
     * @param usableNow  现在能不能用（没过期、没用完、券没被暂停）
     */
    public record MyCouponVO(String userCouponNo, String couponNo, String title,
                             String benefitText, String entityNo, String redeemMode,
                             String redeemCode, Long minAmountMinor,
                             int timesTotal, int timesUsed, int remaining,
                             long expireAt, String status, boolean usableNow,
                             /** 发券的店（原型 s24「张记粮油 · 全店」）；取不到时为空 */
                             String merchantName,
                             /** 适用范围一句话（「全店」「指定商品」）；由端上按 scopeType 说，这里给原值 */
                             String scopeType, String documentNo) {
    public MyCouponVO(String userCouponNo, String couponNo, String title, String benefitText, String entityNo, String redeemMode, String redeemCode, Long minAmountMinor, int timesTotal, int timesUsed, int remaining, long expireAt, String status, boolean usableNow, String merchantName, String scopeType) {
        this(userCouponNo, couponNo, title, benefitText, entityNo, redeemMode, redeemCode, minAmountMinor, timesTotal, timesUsed, remaining, expireAt, status, usableNow, merchantName, scopeType, null);
    }
    public MyCouponVO withDocumentNo(String number) {
        return new MyCouponVO(userCouponNo, couponNo, title, benefitText, entityNo, redeemMode, redeemCode, minAmountMinor, timesTotal, timesUsed, remaining, expireAt, status, usableNow, merchantName, scopeType, number);
    }

    }

    /**
     * 一次发放的结果。
     *
     * @param skipped     跳过多少人。<b>它必须显示出来</b> ——
     *                    商家选了 37 个人、实发 25 张，只说「发放成功」的话，
     *                    他会以为发出去 37 张，直到某个顾客说没收到
     * @param skipReasons 每一类跳过多少：{@code ALREADY_HAS}（已达每人上限）、
     *                    {@code UNREACHABLE}（线索会员/已退订/还没注册）、
     *                    {@code SOLD_OUT}（券发完了）
     * @param audiences   发给了哪些受众项（按标签 / 分层 / 人群，取或）。旧批次只有 segmentNo，这里为空 ——
     *                    此前按标签发的批次在发放记录里会显示成「全部会员」，因为那一页只认 segmentNo
     * @param usedCount   这一批里用过的张数（至少核销一次）。券不推送、没有「来了」，效果按已用算（原型 m19）
     * @param usedAmountMinor 这一批人发放后用这张券省下的钱（分，已撤销的不算）。
     *                    <b>发放接口返回时两者为 0</b>：刚发出去，还没人用
     */
    public record CouponIssueVO(String issueNo, String couponNo, String segmentNo,
                                int planned, int issued, int skipped,
                                List<SkipReason> skipReasons, long amountMinor,
                                String operatorNo, long issuedAt,
                                List<ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem> audiences,
                                int usedCount, long usedAmountMinor, String documentNo) {
    public CouponIssueVO(String issueNo, String couponNo, String segmentNo, int planned, int issued, int skipped, List<SkipReason> skipReasons, long amountMinor, String operatorNo, long issuedAt, List<ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem> audiences, int usedCount, long usedAmountMinor) {
        this(issueNo, couponNo, segmentNo, planned, issued, skipped, skipReasons, amountMinor, operatorNo, issuedAt, audiences, usedCount, usedAmountMinor, null);
    }
    public CouponIssueVO withDocumentNo(String number) {
        return new CouponIssueVO(issueNo, couponNo, segmentNo, planned, issued, skipped, skipReasons, amountMinor, operatorNo, issuedAt, audiences, usedCount, usedAmountMinor, number);
    }


        public record SkipReason(String reason, int count) {
        }
    }

    /**
     * 顾客能看到、能领的一张券（领券中心 / 商品页 / 店铺页）。<b>只有下单可抵扣的现金券与折扣券</b> ——
     * 兑换券、包邮券下单时减不了钱，C 端那套 {@code Coupon} 形状也表达不了它们。
     *
     * @param validDays 领取后 N 天有效（相对有效期）；绝对有效期时为 null，看 startAt / endAt
     * @param received  这个人已经领满了（按每人限领算）
     */
    public record CustomerCoupon(String couponNo, String title, String benefitMode,
                                 long benefitValue, long capMinor, long minAmountMinor,
                                 String entityNo, String funder, long startAt, long endAt,
                                 Integer validDays, int remain, boolean received, String status, String documentNo) {
    public CustomerCoupon(String couponNo, String title, String benefitMode, long benefitValue, long capMinor, long minAmountMinor, String entityNo, String funder, long startAt, long endAt, Integer validDays, int remain, boolean received, String status) {
        this(couponNo, title, benefitMode, benefitValue, capMinor, minAmountMinor, entityNo, funder, startAt, endAt, validDays, remain, received, status, null);
    }
    public CustomerCoupon withDocumentNo(String number) {
        return new CustomerCoupon(couponNo, title, benefitMode, benefitValue, capMinor, minAmountMinor, entityNo, funder, startAt, endAt, validDays, remain, received, status, number);
    }


        /** 与下单算价同一个实现 */
        public long discountFor(long base) {
            return CouponCalculation.discount(benefitMode, benefitValue, capMinor, base);
        }
    }

    /**
     * 一笔核销：谁、哪天、用了哪张券、减了多少。
     *
     * @param documentNo   券号，与顾客券包里看到的一致
     * @param phoneMasked  顾客手机号（脱敏）；没留过手机号为空
     * @param storeNo      到店核销的门店；下单抵扣的没有记门店，为空
     * @param operatorNo   到店核销的店员；下单抵扣为空
     * @param amountMinor  减了多少（分）。到店兑换给的是东西，为 0
     * @param orderNo      下单抵扣的订单；到店核销为空
     * @param revertedAt   订单取消、券退回的时刻；没退回为空
     */
    public record CouponUsageVO(String usageNo, String couponNo, String title, String userCouponNo,
                                String documentNo, String phoneMasked, String redeemMode, String storeNo,
                                String operatorNo, int times, long amountMinor, String currency, String orderNo,
                                long usedAt, Long revertedAt) {
    }

    /**
     * 顾客手里的一张券（下单可抵扣的那种）。
     *
     * @param expireAt 到期时刻（领取时就算好落库的那个）
     */
    public record HeldCoupon(String userCouponNo, CustomerCoupon coupon, String status,
                             boolean usableNow, long receivedAt, Long usedAt, long expireAt, String documentNo) {
    public HeldCoupon(String userCouponNo, CustomerCoupon coupon, String status, boolean usableNow, long receivedAt, Long usedAt, long expireAt) {
        this(userCouponNo, coupon, status, usableNow, receivedAt, usedAt, expireAt, null);
    }
    public HeldCoupon withDocumentNo(String number) {
        return new HeldCoupon(userCouponNo, coupon, status, usableNow, receivedAt, usedAt, expireAt, number);
    }

    }

    /** 柜台上这张券怎么用 */
    public enum CounterCouponUse {
        /** 抵扣券：放进报价的 {@code couponNos} */
        ORDER_DISCOUNT,
        /** 到店兑换券：一次性，扫顾客出示的核销码核销 */
        STORE_EXCHANGE,
        /** 次卡：能核销多次，同样扫码核销 */
        TIMES_CARD
    }

    /**
     * 会员名下此刻能用的一张券（柜台选券）。
     *
     * @param userCouponNo   放进报价 {@code couponNos} 的标识；只有抵扣券有，兑换券和次卡为空，要扫顾客的核销码
     * @param benefitText    券面上那句话
     * @param benefitValue   减多少，或万分比折扣（8500 = 八五折）
     * @param minAmount      满多少可用，空 = 无门槛
     * @param currency       金额币种；2026-12-22 之前发出的券没有记，为空时按门店币种
     * @param remainingTimes 还能用几次
     */
    public record CounterCouponVO(CounterCouponUse use, String userCouponNo, String couponNo, String title,
                                  String benefitText, String benefitMode, Long benefitValue, Long maxDiscountAmount,
                                  Long minAmount, String currency, int totalTimes, int remainingTimes, long expireAt) {
    }
}
