package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import java.time.LocalDateTime;
import java.util.List;

/** 把券发到人手上：顾客自领、商家定向发放、平台发给指定的人、活动奖励（会员营销库 {@code ent_grant} / {@code ent_instance}）。 */
public interface CouponGrantService {

    /**
     * 顾客领一张。
     *
     * @param requestKey 同一个键重复提交，返回第一次领到的那张；可空
     * @return 领到的券号，用 {@link CouponWalletService} 取内容
     */
    String claim(String userNo, String couponNo, String requestKey);

    /**
     * 按人群定向发券。跳过的人数与原因写进批次并返回；超出预算整批拒绝，不发一半。
     *
     * @param segmentNo  旧入参：一个人群号或预设键；给了 {@code audiences} 就以后者为准
     * @param requestKey 同一个键重复提交，返回第一次那一批；换了发放对象则拒绝。可空
     */
    CouponIssueVO issue(String entityNo, String couponNo, String segmentNo, List<AudienceItem> audiences,
                        String operatorNo, String requestKey, boolean reachableOnly);

    /**
     * 平台发给指定的一个人，记一条发放记录。限领、库存、预算与自领同一套，不满足整批拒绝。
     *
     * @param target 发放对象的类型与说明，原样留在记录里
     * @return 批次号
     */
    String issueTo(String couponNo, String userNo, int count, DirectTarget target, String operatorNo);

    record DirectTarget(String target, String targetDesc) {
    }

    /**
     * 活动奖励：给一个人发 {@code count} 张，要么都发要么都不发。
     *
     * @param requestKey 这一份奖励的键。同一个活动、同一个人、同一个键只发一次，重复调用什么都不做
     */
    void reward(String userNo, String couponNo, int count, String activityNo, String requestKey);

    /** 上面这份奖励的发放号，由键算出。批量发之前先用它筛掉发过的人 */
    String rewardGrantNo(String activityNo, String userNo, String requestKey);

    /**
     * 次卡下单时占名额：超过总量上限或每人限购就拒绝，几行要么都占住要么都不占。没绑次卡的规格跳过。
     *
     * @param lines {@code owed} 是要买的张数，还没有付清时刻
     */
    void holdSold(List<SoldCards> lines);

    /** 放开一个订单行占的名额；没占过、已经发了卡、已经放开的都不动 */
    void releaseSold(String orderNo, String lineNo);

    /** 卖出去的次卡：没发过就按下单时那一版发，发过而现在该有的变少了就收回；发过的名额不因退款退回。重复调用结果一样 */
    void syncSold(SoldCards sold);

    /** {@link #syncSold} 出错之后记一笔「没发出去」，商家看得到；已经发过的不动 */
    void markIssueFailed(SoldCards sold);

    /** 没发出去的次卡记录里存的订单行 */
    record SoldLine(String lineNo, String skuNo) {
    }

    /**
     * @param lineNo    订单行号；一行只发一次
     * @param userNo    买家；空 = 不知道发给谁，只记「没发出去」
     * @param orderedAt 下单时刻（UTC），决定按哪一版发
     * @param paidAt    付清时刻（UTC），有效期从这里起算
     * @param owed      现在该有几张：付清了的行数量减去已退；退完、取消的为 0
     */
    record SoldCards(String orderNo, String lineNo, String skuNo, String userNo, String entityNo, String storeNo,
                     LocalDateTime orderedAt, LocalDateTime paidAt, int owed) {
    }

    /** 商家定向发放的记录，新的在前。{@code couponNo} 为空取全部 */
    List<CouponIssueVO> issues(String entityNo, String couponNo);
}
