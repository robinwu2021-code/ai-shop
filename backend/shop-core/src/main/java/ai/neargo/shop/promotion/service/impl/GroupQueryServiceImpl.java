package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.assembler.GroupViewAssembler;
import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.OpsGroupVOs;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.entity.MktGroupMember;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupBuyMapper;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupMemberMapper;
import ai.neargo.shop.promotion.service.GroupQueryService;
import ai.neargo.shop.spi.marketing.GroupRulePort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 拼团查询：买家列表与详情、商品详情的拼团块、我参加与我发起的团、商家与平台的团列表。只读。 */
@Service
public class GroupQueryServiceImpl implements GroupQueryService {

    private final GroupBuyMapper groupBuyMapper;
    private final GroupMemberMapper memberMapper;
    private final MerchantQueryPort merchantPort;
    private final GoodsQueryPort goodsPort;
    private final GroupRulePort groupRulePort;
    private final GroupBuyFinder finder;
    private final GroupViewAssembler views;

    public GroupQueryServiceImpl(GroupBuyMapper groupBuyMapper,
                                 GroupMemberMapper memberMapper,
                                 MerchantQueryPort merchantPort,
                                 GoodsQueryPort goodsPort,
                                 GroupRulePort groupRulePort,
                                 GroupBuyFinder finder,
                                 GroupViewAssembler views) {
        this.groupBuyMapper = groupBuyMapper;
        this.memberMapper = memberMapper;
        this.merchantPort = merchantPort;
        this.goodsPort = goodsPort;
        this.groupRulePort = groupRulePort;
        this.finder = finder;
        this.views = views;
    }

    @Override
    public List<GroupBuyVO> groupBuyList() {
        return scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                        .in(MktGroupBuy::getStatus, List.of(MktGroupBuy.OPEN, MktGroupBuy.FORMED))
                        /*
                         * 买家开的团要等发起人付了款（成员 ≥ 1）才露出来：
                         * 下单即建团，而下了单不付的人会留下一个零人的团 —— 挂在列表里没人能懂。
                         * 商家开的团一开出来就该被看见，那是它存在的意义。
                         */
                        .and(w -> w.isNull(MktGroupBuy::getInitiatorUserNo)
                                .or().gt(MktGroupBuy::getJoinedCount, 0))
                        .orderByDesc(MktGroupBuy::getId))).stream()
                .map(g -> views.toGroupBuyVO(g, false)).toList();
    }

    @Override
    public Optional<GroupVOs.GoodsGroupVO> goodsGroup(String goodsNo) {
        var snap = goodsPort.snapshotOfGoods(goodsNo).filter(s -> s.onSale()).orElse(null);
        if (snap == null) {
            return Optional.empty();
        }
        var rule = groupRulePort.activeRuleFor(snap.merchantNo(), goodsNo).orElse(null);
        if (rule == null || rule.groupPriceMinor() <= 0 || rule.groupPriceMinor() >= snap.price()) {
            // 与开团同一道校验：开不出来的团，详情页就不给「开团」按钮
            return Optional.empty();
        }
        long now = System.currentTimeMillis();
        List<GroupBuyVO> open = scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                        .eq(MktGroupBuy::getGoodsNo, goodsNo)
                        .eq(MktGroupBuy::getStatus, MktGroupBuy.OPEN)
                        .gt(MktGroupBuy::getEndAt, UtcTime.of(now))
                        // 零人的买家团不露出来，理由同 groupBuyList
                        .and(w -> w.isNull(MktGroupBuy::getInitiatorUserNo)
                                .or().gt(MktGroupBuy::getJoinedCount, 0))
                        .last("limit 20"))).stream()
                // 差人最少的在前：离成团最近的那个最值得点
                .sorted(Comparator.comparingInt(g -> nz(g.getMinCount()) - nz(g.getJoinedCount())))
                .limit(3)
                .map(g -> views.toGroupBuyVO(g, false)).toList();
        return Optional.of(new GroupVOs.GoodsGroupVO(goodsNo, rule.activityNo(),
                rule.groupPriceMinor(), Math.max(2, rule.minCount()), rule.groupHours(), open));
    }

    @Override
    public GroupBuyVO groupBuyDetail(String groupNo) {
        MktGroupBuy g = finder.require(groupNo);
        String userNo = SecurityUtils.currentUserNoOrNull();
        return views.toGroupBuyVO(g, userNo != null && findMember(groupNo, userNo) != null);
    }

    @Override
    public List<GroupBuyVO> myJoinedGroups() {
        String userNo = SecurityUtils.currentUserNo();
        List<String> nos = scoped(() -> memberMapper.selectList(Wrappers.<MktGroupMember>lambdaQuery()
                        .eq(MktGroupMember::getUserNo, userNo)
                        .orderByDesc(MktGroupMember::getId))).stream()
                .map(MktGroupMember::getGroupNo).distinct().toList();
        if (nos.isEmpty()) {
            return List.of();
        }
        Map<String, MktGroupBuy> byNo = scoped(() -> groupBuyMapper.selectList(
                        Wrappers.<MktGroupBuy>lambdaQuery().in(MktGroupBuy::getGroupNo, nos))).stream()
                .collect(Collectors.toMap(MktGroupBuy::getGroupNo, g -> g, (a, b) -> a));
        // 顺序按我参团的先后（最近在前），不按 IN 查出来的顺序
        return nos.stream().map(byNo::get).filter(Objects::nonNull)
                .map(g -> views.toGroupBuyVO(g, true)).toList();
    }

    @Override
    public List<GroupBuyVO> myHostedGroups() {
        String userNo = SecurityUtils.currentUserNo();
        return scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                        .eq(MktGroupBuy::getInitiatorUserNo, userNo)
                        .orderByDesc(MktGroupBuy::getId)))
                .stream().map(g -> views.toGroupBuyVO(g, true)).toList();
    }

    @Override
    public List<GroupBuyVO> merchantGroups(String merchantNo) {
        return scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                        .eq(MktGroupBuy::getEntityNo, merchantNo)
                        .orderByDesc(MktGroupBuy::getId)))
                .stream().map(g -> views.toGroupBuyVO(g, false)).toList();
    }

    @Override
    public GroupBuyVO merchantGroup(String merchantNo, String groupNo) {
        return views.toGroupBuyVO(finder.requireOfMerchant(merchantNo, groupNo), false);
    }

    @Override
    public List<OpsGroupVOs.OpsGroupVO> opsGroups(String status) {
        /*
         * **不用 scoped()**：这是运营端的全量拼团队列，这一页上有商家名。
         * `scoped()` 那句注释（「团购是公共内容，分享链接要能打开」）对 C 端成立，
         * 对运营治理页不成立 —— **同一个包装被两拨调用方共用，
         * 于是 C 端的理由把运营端也一起豁免了**。
         * C 端那几处照旧走 scoped()。
         */
        return groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                .eq(status != null && !status.isBlank(), MktGroupBuy::getStatus, status)
                .orderByDesc(MktGroupBuy::getId)).stream()
                .map(g -> new OpsGroupVOs.OpsGroupVO(
                        g.getGroupNo(), g.getEntityNo(), merchantNameOf(g.getEntityNo()),
                        g.getTitle(), nz(g.getOriginPriceAmount()), nz(g.getGroupPriceAmount()),
                        nz(g.getMinCount()),
                        // ★ 已参团**人数**。C 端 VO 的同名字段是 boolean「我参没参团」，
                        //   发过去 false 当人数用，页面上就是一个不报错的错数字
                        nz(g.getJoinedCount()),
                        g.getStatus(), nz(UtcTime.millis(g.getEndAt())), millis(g.getCreatedAt())))
                .toList();
    }

    private String merchantNameOf(String merchantNo) {
        return merchantPort.find(merchantNo)
                .map(MerchantQueryPort.MerchantBrief::merchantName).orElse("");
    }

    private MktGroupMember findMember(String groupNo, String userNo) {
        return scoped(() -> memberMapper.selectOne(Wrappers.<MktGroupMember>lambdaQuery()
                .eq(MktGroupMember::getGroupNo, groupNo)
                .eq(MktGroupMember::getUserNo, userNo).last("limit 1")));
    }

    /**
     * 拼团是**公共内容**（分享出去的链接要能打开），不该被会话维度过滤。
     * 权限由方法内的显式判定负责。
     */
    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static long millis(LocalDateTime t) {
        return t == null ? 0L
                : t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
