package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.promotion.assembler.GroupViewAssembler;
import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupBuyMapper;
import ai.neargo.shop.promotion.port.GroupJoinPortImpl;
import ai.neargo.shop.promotion.service.GroupOpenService;
import ai.neargo.shop.spi.fulfillment.GroupPickupPort;
import ai.neargo.shop.spi.marketing.GroupRulePort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.PickupQueryPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.function.Supplier;

/** 开团与参团。付款后落成员、判成团在 {@code GroupJoinPortImpl}。 */
@Service
public class GroupOpenServiceImpl implements GroupOpenService {

    private final GroupBuyMapper groupBuyMapper;
    private final PickupQueryPort pickupPort;
    private final GroupPickupPort groupPickupPort;
    private final GoodsQueryPort goodsPort;
    private final GroupRulePort groupRulePort;
    private final PlatformSwitchPort switchPort;
    private final GroupJoinPortImpl joinPort;
    private final GroupViewAssembler views;

    private SequenceNumbers numbers;

    @Autowired
    public void setSequenceNumbers(SequenceNumbers numbers) {
        this.numbers = numbers;
    }

    public GroupOpenServiceImpl(GroupBuyMapper groupBuyMapper,
                                PickupQueryPort pickupPort,
                                GroupPickupPort groupPickupPort,
                                GoodsQueryPort goodsPort,
                                GroupRulePort groupRulePort,
                                PlatformSwitchPort switchPort,
                                GroupJoinPortImpl joinPort,
                                GroupViewAssembler views) {
        this.groupBuyMapper = groupBuyMapper;
        this.pickupPort = pickupPort;
        this.groupPickupPort = groupPickupPort;
        this.goodsPort = goodsPort;
        this.groupRulePort = groupRulePort;
        this.switchPort = switchPort;
        this.joinPort = joinPort;
        this.views = views;
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public GroupBuyVO createGroupBuy(CreateGroupBuyCommand cmd) {
        String userNo = SecurityUtils.currentUserNo();
        /*
         * 价、人数、时限取这件货在跑的拼团活动（设计 D7），与下单开团（openGroup）同一个实现。
         * 此前读的是商品上的两列，而那两列已经挪进活动、恒为空 —— 这条路一律「未开放拼团」。
         *
         * **不再自动把发起人算成第一人**：成员只在付款成功时落。
         * 开完团端上紧接着带团号去下单，付了款他才是第一人。
         */
        MktGroupBuy g = joinPort.openBuyerGroup(userNo, cmd.goodsNo(), cmd.pickupNo());

        /*
         * 勾了「送到我家」→ 建团粒度临时自提点（ADR-005）。
         * **承接人恒为发起人本人**，Port 的签名里没有「指定他人」这个可能 ——
         * 一旦能指定别人，就是团长招募换了个名字。
         */
        if (cmd.neighborAddress() != null && !cmd.neighborAddress().isBlank()) {
            groupPickupPort.createForGroup(g.getGroupNo(), userNo,
                    views.nicknameOf(userNo) + "家", cmd.neighborAddress(), cmd.neighborTimeSlot());
        }
        return views.toGroupBuyVO(g, false);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public GroupBuyVO createMerchantGroup(String merchantNo, String goodsNo, String activityNo, String pickupNo) {
        var snap = goodsPort.snapshotOfGoods(goodsNo)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        // 只能给自己的货开团 —— 不校验的话，任何商家都能拿别人的货开团并把单收进自己店
        if (!merchantNo.equals(snap.merchantNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!snap.onSale()) {
            // 没上架的货开了团，用户点进去是一个买不了的页面
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        /*
         * ★ **团购规则来自活动，不再来自商品**（2026-09-18）。
         *
         * 此前读的是 `snap.groupPriceMinor()` / `groupMinCount()`，两列长在
         * `prd_goods` 上 —— 于是一件货一辈子只有一个团购价。挪进活动之后，
         * 同一件货才可能在不同时间参加不同的团。
         *
         * **不要 activityNo 参数**：一件货同时只能在一个团购活动里是服务端硬校验，
         * 从货就能唯一反查出活动。让调用方先挑活动是多一处可以挑错的地方 ——
         * 挑了 A 活动却开了 B 活动的货，两边都说得通，账上是一个错价。
         *
         * 开团这一步仍然**不能临时定价**：价由活动定，与从前由商品定同一条理由 ——
         * 否则同一件货会有两个价，而 C 端已经看到过另一个。
         */
        var rule = groupRulePort.activeRuleFor(merchantNo, snap.goodsNo())
                .orElseThrow(() -> BizException.of(ErrorCode.ORDER_STATE_ILLEGAL));
        if (activityNo != null && !activityNo.isBlank() && !activityNo.equals(rule.activityNo())) {
            /*
             * 页面上选的活动（s34 第一行）与这件货此刻真正所在的活动对不上：
             * 活动在选完之后被结束 / 换了货。按页面的开，价就是另一个活动的价。
             */
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        if (pickupNo != null && !pickupNo.isBlank() && pickupPort.find(pickupNo).isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (rule.groupPriceMinor() <= 0 || rule.groupPriceMinor() >= snap.price()) {
            // 成团价不低于原价 = 一个不省钱的团。建活动那一步没拦住就在这儿拦
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }

        MktGroupBuy g = new MktGroupBuy();
        g.setGroupNo(numbers.next(BizNumber.GROUP_BUY));
        /*
         * initiatorUserNo 留空 = **这是商家开的团**。
         * 填上店主的 userNo 会让它同时出现在店主的「我发起的团」里，
         * 而那一页的签收与核销是按个人发起人设计的（货送到他家），语义完全不同。
         */
        g.setInitiatorUserNo(null);
        g.setActivityNo(rule.activityNo());
        // 成团范围（s34 第三行）：一车送到一个点。不选 = 不限点，按各人下单配到的点
        g.setPickupNo(pickupNo == null || pickupNo.isBlank() ? null : pickupNo);
        g.setGoodsNo(snap.goodsNo());
        /*
         * 钉住规格：团价只对上面校验过的那个规格（商品的首个规格）成立。
         * 此前不钉，参团的人买哪个规格都按团价 —— 多规格的货，贵的那个规格被拉到团价（与买家开团一致）。
         */
        g.setSkuNo(snap.skuNo());
        g.setEntityNo(merchantNo);
        g.setTitle(snap.title());
        g.setCover(snap.cover());
        g.setGroupPriceAmount(rule.groupPriceMinor());
        g.setOriginPriceAmount(snap.price());
        g.setMinCount(Math.max(2, rule.minCount()));
        g.setJoinedCount(0);
        /*
         * 与用户发起的团**走同一个开关** —— 两条建团路径少管一条，
         * 开关就等于没开：商家自己开的团恰恰是最需要审的那种
         * （把原价标高再打「团购价」）。
         */
        g.setStatus(switchPort.bool("group.audit", false) ? MktGroupBuy.PENDING : MktGroupBuy.OPEN);
        /*
         * 成团时限**取活动的配置**（TDD-营销-活动统一模型与集单 §1.3 ②）。
         * 此前写死 7 天：活动里配的时限不生效，而界面上显示的是活动里那个数。
         */
        g.setEndAt(UtcTime.of(System.currentTimeMillis() + Duration.ofHours(rule.groupHours()).toMillis()));
        scoped(() -> groupBuyMapper.insert(g));
        return views.toGroupBuyVO(g, false);
    }

    /**
     * 旧版「直接参团」。参团已改成带团号下单、付款成功才算成员（设计 D1）——
     * 这里不再落成员行：没付钱的成员会让「还差 N 人」变少，而到期也没有钱可退。
     * 旧版 C 端收到这条会提示升级，而不是以为自己参上了。
     */
    @Override
    public GroupVOs.JoinResultVO join(String groupNo) {
        // 仍然要求登录：路由是放行的，登录与否靠这一句判 —— 匿名调用该拿 401，而不是一句「请升级」
        SecurityUtils.currentUserNo();
        throw BizException.of(ErrorCode.GROUP_JOIN_NEEDS_UPGRADE);
    }

    /**
     * 拼团是**公共内容**（分享出去的链接要能打开），不该被会话维度过滤。
     * 权限由方法内的显式判定负责。
     */
    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
