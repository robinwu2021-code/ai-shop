package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.OpsGroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupPickupOrderVO;
import ai.neargo.shop.promotion.dto.GroupVOs.JoinResultVO;

import java.util.List;
import java.util.Optional;

/** 团购与求团（[API 清单 §2.8 / §3.8]）。列表与详情游客可看 —— 分享出去的链接要能打开。 */
public interface GroupService {

    List<GroupBuyVO> groupBuyList();

    GroupBuyVO groupBuyDetail(String groupNo);

    /**
     * 商品详情的拼团块（原型 s21）：这件货现在能不能开团、按什么价几人成团，以及正在拼的团（最多 3 个）。
     * 这件货没有在跑的拼团活动时为空。
     */
    Optional<GroupVOs.GoodsGroupVO> goodsGroup(String goodsNo);

    JoinResultVO join(String groupNo);

    /** 到期未成团的团置为 FAILED 并退款，返回改了几个。由 {@code GroupExpireJob} 每分钟调 */
    int expireOverdue(long now);

    /**
     * C 端发起团（C-GB-05）。商品必须已开放拼团 —— 团购价由商家在商品上配，
     * 用户只是把它「开出来」，不能自己定价。
     */
    GroupBuyVO createGroupBuy(CreateGroupBuyCommand cmd);

    /** 我发起的团。发起人要在这里看待取订单、做签收与核销 */
    List<GroupBuyVO> myHostedGroups();

    /**
     * 我参加过的团（开团也算参加），按我参团的先后、最近在前（TDD-C端拼团买家流程 p12）。
     * 与 {@link #myHostedGroups()} 不同：那个是邻里自提的发起人，要签收核销；这个是买家看自己的团。
     */
    List<GroupBuyVO> myJoinedGroups();

    /**
     * <b>商家</b>开的团（B-11.9）。
     *
     * <p>与 {@link #myHostedGroups()} 是两回事：那个按发起人（C 端用户）查，
     * 这个按主体查。库上用 {@code initiator_user_no} 是否为空区分两者 ——
     * 商家开的团没有个人发起人，成团后的取货由门店承接，不是某个邻居家。
     */
    List<GroupBuyVO> merchantGroups(String merchantNo);

    /**
     * 商家开团。团购价与起团人数都来自**商品上已配好的拼团设置** ——
     * 商家不能在开团这一步临时定价，否则同一件货会有两个价，而 C 端已经看到过旧的那个。
     */
    GroupBuyVO createMerchantGroup(String merchantNo, String goodsNo, String activityNo, String pickupNo);

    /** 商家看自己的一个团（s10）。别家的团当不存在 */
    GroupBuyVO merchantGroup(String merchantNo, String groupNo);

    /** 商家散团（s10）：还在拼的团置 FAILED，参团的已付款子单逐张全额退款 */
    GroupBuyVO dissolve(String merchantNo, String groupNo, String reason);

    /** 本团待取订单。<b>作用域限本团</b>，且只有发起人能看 */
    List<GroupPickupOrderVO> groupPickupOrders(String groupNo);

    /** 批次签收：发起人确认整车货已到（必须在逐单核销之前） */
    GroupBuyVO confirmGroupBatch(String groupNo);

    /** 发起人核销本团某一单。核销码必须属于本团 */
    GroupPickupOrderVO verifyGroupPickup(String groupNo, String verifyCode);

    /**
     * @param neighborAddress 勾了「送到我家」时的完整地址；为空表示走常规自提点
     */
    record CreateGroupBuyCommand(String goodsNo, String pickupNo,
                                 String neighborAddress, String neighborTimeSlot) {
    }

    /**
     * 平台拼团列表。**不按商家过滤**——平台要看到所有团。
     *
     * @param status 为空给全部
     */
    List<OpsGroupVOs.OpsGroupVO> opsGroups(String status);

    /**
     * 平台中止拼团（P-8.1.2）。团置 {@code FAILED}，参团的人按流团处理。
     *
     * <p>此前平台对拼团**没有任何干预手段**：商家开了个违规团、或者标错了原价
     * 把「团购价」做成比原价还高，运营只能去改数据库。
     *
     * <p>只给「中止」不给「强制成团」：中止是止损，成团是替商家做生意决定——
     * 后者一旦出错（商家备不出货），承担后果的是不知情的用户。
     *
     * @param reason 中止理由，**必填且会展示给参团用户** —— 团没了总得给个说法
     */
    GroupBuyVO abortGroup(String groupNo, String reason, String operatorNo);

    /**
     * 审核一个待上线的团（开关 {@code group.audit} 打开时才会有待审的团）。
     *
     * <p>通过 → {@code PENDING → OPEN}（这一刻起 C 端可见、可参团）；
     * 驳回 → {@code PENDING → FAILED}，<b>理由必填</b>：商家会原样看到它。
     *
     * <p>两条业务校验放在这里而不是只做 UI 提示：
     * <b>1 个人不叫团</b>（minCount ≥ 2）、<b>团购价必须低于原价</b> ——
     * 后者若不成立，「团购」这个词本身就是假的，而它已经印在 C 端页面上了。
     *
     * @param pass   通过或驳回
     * @param reason 驳回理由；通过时可空
     */
    GroupBuyVO auditGroup(String groupNo, boolean pass, String reason, String operatorNo);

    /**
     * 运营直接改团的状态（跨状态干预，与 {@link #abortGroup} 的区别是它不限定目标态）。
     *
     * <p><b>只允许合法迁移</b>：PENDING→OPEN/FAILED、OPEN→FORMED/FAILED。
     * 不校验的话，运营可以把一个已失败的团改回 OPEN，而参团人早就被退款了。
     */
    GroupBuyVO setGroupStatus(String groupNo, String status, String operatorNo);
}
