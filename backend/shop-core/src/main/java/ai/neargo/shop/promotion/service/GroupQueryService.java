package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.OpsGroupVOs;

import java.util.List;
import java.util.Optional;

/** 拼团查询。列表与详情游客可看 —— 分享出去的链接要能打开。 */
public interface GroupQueryService {

    List<GroupBuyVO> groupBuyList();

    /**
     * 商品详情的拼团块（原型 s21）：这件货现在能不能开团、按什么价几人成团，以及正在拼的团（最多 3 个）。
     * 这件货没有在跑的拼团活动时为空。
     */
    Optional<GroupVOs.GoodsGroupVO> goodsGroup(String goodsNo);

    GroupBuyVO groupBuyDetail(String groupNo);

    /**
     * 我参加过的团（开团也算参加），按我参团的先后、最近在前（TDD-C端拼团买家流程 p12）。
     * 与 {@link #myHostedGroups()} 不同：那个是邻里自提的发起人，要签收核销；这个是买家看自己的团。
     */
    List<GroupBuyVO> myJoinedGroups();

    /** 我发起的团。发起人要在这里看待取订单、做签收与核销 */
    List<GroupBuyVO> myHostedGroups();

    /**
     * <b>商家</b>开的团（B-11.9）。
     *
     * <p>与 {@link #myHostedGroups()} 是两回事：那个按发起人（C 端用户）查，
     * 这个按主体查。库上用 {@code initiator_user_no} 是否为空区分两者 ——
     * 商家开的团没有个人发起人，成团后的取货由门店承接，不是某个邻居家。
     */
    List<GroupBuyVO> merchantGroups(String merchantNo);

    /** 商家看自己的一个团（s10）。别家的团当不存在 */
    GroupBuyVO merchantGroup(String merchantNo, String groupNo);

    /**
     * 平台拼团列表。**不按商家过滤**——平台要看到所有团。
     *
     * @param status 为空给全部
     */
    List<OpsGroupVOs.OpsGroupVO> opsGroups(String status);
}
