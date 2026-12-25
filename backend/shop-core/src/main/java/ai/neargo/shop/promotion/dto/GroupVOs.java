package ai.neargo.shop.promotion.dto;

import java.util.List;

/** 团购与求团的对外结构（对齐契约）。 */
public final class GroupVOs {

    private GroupVOs() {
    }

    /**
     * 商家团 / 邻里团 —— **字段与契约 `GroupBuy` 一一对应**。
     *
     * <p>此前这里是另一套名字：`merchantNo`+`merchantName` 而不是整块 `merchant`，
     * `groupPriceMinor`↔`groupPrice`、`originPriceMinor`↔`basePrice`、`endAt`↔`expireAt`，
     * 而 `reached` / `need` / `members` / `pickupName` / `initiatorAvatar` 一个都没有。
     * 症状不是少一块，是**卡片上每一个数字都是 NaN**：
     * 「¥NaN.NaN」「还差 [空] 人成团」「NaN:NaN:NaN」——
     * B 端开完团看不出团价，C 端买家看不出要差几个人、也看不出还剩多久。
     * 团开了等于没开，而接口一路 200。
     *
     * <p>{@code reached} / {@code need} 由后端算：**「差几人」是成团规则的一部分**，
     * 端上各算一遍迟早与后端的成团判断分叉，而分叉的表现是「显示已成团、
     * 下单还是原价」。
     *
     * @param initiatorNickname C 端发起人昵称；商家开的团为 null
     * @param isOwner           当前用户是不是发起人 —— 决定要不要露出签收与核销入口
     * @param neighborPickup    勾了「送到我家」时的邻里自提点（ADR-005），否则 null
     */
    public record GroupBuyVO(String groupNo, String goodsNo, String title, String cover,
                             MerchantBriefVO merchant,
                             String initiatorNickname, String initiatorAvatar,
                             String pickupNo, String pickupName,
                             long basePrice, long groupPrice,
                             int minCount, int joinedCount,
                             boolean reached, int need,
                             long expireAt, List<MemberVO> members,
                             boolean joined, boolean isOwner,
                             /**
                              * OPEN / FORMED / FAILED。**不能用 `reached` 代替它** ——
                              * 平台中止的团（FAILED）人数可能已经够了，只看 reached
                              * 会把一个已经作废的团显示成正常可参的团。
                              */
                             String status,
                             NeighborPickupVO neighborPickup,
                             /** 开团时依据的拼团活动。存量团为空 */
                             String activityNo,
                             /** 活动名（团详情「活动」那一行）。存量团为空 */
                             String activityName,
                             /** 当前买家在这个团里的那一单（pmt_group_member.sub_order_no）。
                                 没参团 / 未登录为 null。团页「查看订单」、我的拼团靠它（TDD-C端拼团买家流程） */
                             String myOrderNo) {
    }

    /**
     * 参团的邻居。
     *
     * <p><b>没有件数</b>：参团是一人一份 —— 成团判断、「还差 N 人」的文案、
     * `joinedCount` 全部按人算，库里也没有存过件数。契约上原先有个 `qty`，
     * 页面照着渲染 `×{qty}`，而它<b>从来没有值</b>。
     */
    public record MemberVO(String avatar, String nickname) {
    }

    /**
     * 商品详情的拼团块（s21）。
     *
     * @param groupPrice 成团价（分），「开团 ¥8」
     * @param minCount   几人成团
     * @param groupHours 开团后多少小时内成团
     * @param openGroups 正在拼的团，差人最少的在前，最多 3 个
     */
    public record GoodsGroupVO(String goodsNo, String activityNo, long groupPrice, int minCount,
                               int groupHours, List<GroupBuyVO> openGroups) {
    }

    /**
     * 邻里自提点。<b>没有任何费用字段</b> —— 零报酬是结构本身，不是默认值（ADR-005）。
     *
     * @param address    成团前只到楼栋，认不出楼栋时整段不给；成团后只给参了团的人与商家、平台完整门牌（B13），发起人始终看得到。脱敏在下发处做
     * @param receivedAt 批次签收时间；为 null 表示货还没到发起人手里，此时不允许核销
     */
    public record NeighborPickupVO(String pickupNo, String groupNo, String name,
                                   String address, String timeSlot, Long receivedAt) {
    }

    /**
     * 本团待取订单（发起人视角）。
     *
     * @param verifyCode 核销码。<b>只有发起人看得到</b>，参团者看自己那一单即可
     */
    public record GroupPickupOrderVO(String subOrderNo, String buyerNickname, String verifyCode,
                                     String status, List<ItemVO> items) {
    }

    public record ItemVO(String goodsNo, String title, String spec, int qty) {
    }

    /**
     * 参团的结果。**不是裸的团** —— 端上还要知道「这一脚是不是把团踢成了」。
     *
     * <p>后端原先直接返回 {@code GroupBuyVO}，而契约要的是
     * {@code { group, justReached, refundPerMember }}：于是端上 `res.group` 是 undefined，
     * 赋回去之后<b>整个团详情页变成一片空白</b> —— 买家点「参团」，看到一句
     * 「参团成功」，然后什么都没了。
     *
     * <p>{@code justReached} 还带着这个方案的卖点：<b>先参团的邻居也退差价</b>。
     * 不告诉他，他感知不到 —— 而这正是它区别于其它拼团的地方。
     *
     * @param justReached      这一次参团**恰好**让团达成（只有触发那一下为 true）
     * @param refundPerMember  达成时每位已参团邻居退回的差价；未达成为 0
     */
    public record JoinResultVO(GroupBuyVO group, boolean justReached, long refundPerMember) {
    }

    /** 报价卡上的商家。与契约 `MerchantBrief` 同形。 */
    /** @param ratingCount 0 条 = 还没人评过，端上据此显示「暂无评价」而不是 0 颗星 */
    /** @param selfOperated 平台自营 —— 团购卡上同样要标（电商法 §37） */
    public record MerchantBriefVO(String merchantNo, String name, String logo,
                                  double rating, int ratingCount,
                                  boolean verified, int breachCount, boolean selfOperated) {
    }
}
