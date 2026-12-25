package ai.neargo.shop.promotion.assembler;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.entity.MktGroupMember;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupMemberMapper;
import ai.neargo.shop.spi.fulfillment.GroupPickupPort;
import ai.neargo.shop.spi.marketing.GroupRulePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PickupQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** 拼团对外视图的装配：团 + 商家简介 + 发起人 + 自提点 + 参团的邻居 + 我那一单。 */
@Component
public class GroupViewAssembler {

    /** 楼栋：编号后面跟着幢、栋、号楼、座（含繁体）。 */
    private static final Pattern BUILDING = Pattern.compile("[\\p{Nd}A-Za-z一二三四五六七八九十]\\s*(?:[幢栋棟座]|[号號]\\s*[楼樓])");

    private final GroupMemberMapper memberMapper;
    private final MerchantQueryPort merchantPort;
    private final UserQueryPort userPort;
    private final PickupQueryPort pickupPort;
    private final GroupPickupPort groupPickupPort;
    private final GroupRulePort groupRulePort;

    public GroupViewAssembler(GroupMemberMapper memberMapper,
                              MerchantQueryPort merchantPort,
                              UserQueryPort userPort,
                              PickupQueryPort pickupPort,
                              GroupPickupPort groupPickupPort,
                              GroupRulePort groupRulePort) {
        this.memberMapper = memberMapper;
        this.merchantPort = merchantPort;
        this.userPort = userPort;
        this.pickupPort = pickupPort;
        this.groupPickupPort = groupPickupPort;
        this.groupRulePort = groupRulePort;
    }

    public GroupBuyVO toGroupBuyVO(MktGroupBuy g, boolean joined) {
        String me = SecurityUtils.currentUserNoOrNull();
        String initiator = g.getInitiatorUserNo();
        boolean owner = initiator != null && initiator.equals(me);
        MktGroupMember mine = me == null ? null : memberOf(g.getGroupNo(), me);
        var neighbor = groupPickupPort.findByGroup(g.getGroupNo())
                .map(np -> new GroupVOs.NeighborPickupVO(np.pickupNo(), np.groupNo(), np.name(),
                        owner ? np.address() : addressFor(g, mine != null, np.address()),
                        np.timeSlot(), np.receivedAt()))
                .orElse(null);
        int minCount = nz(g.getMinCount());
        int joinedCount = nz(g.getJoinedCount());
        var m = merchantPort.find(g.getEntityNo());
        var pickup = g.getPickupNo() == null ? Optional.<PickupQueryPort.PickupBrief>empty()
                : pickupPort.find(g.getPickupNo());
        return new GroupBuyVO(g.getGroupNo(), g.getGoodsNo(), g.getTitle(), g.getCover(),
                new GroupVOs.MerchantBriefVO(g.getEntityNo(),
                        m.map(MerchantQueryPort.MerchantBrief::merchantName).orElse(""),
                        m.map(MerchantQueryPort.MerchantBrief::logo).orElse(""),
                        m.map(MerchantQueryPort.MerchantBrief::rating).orElse(0d),
                        m.map(MerchantQueryPort.MerchantBrief::ratingCount).orElse(0),
                        m.map(MerchantQueryPort.MerchantBrief::verified).orElse(false),
                        m.map(MerchantQueryPort.MerchantBrief::breachCount).orElse(0),
                        m.map(MerchantQueryPort.MerchantBrief::selfOperated).orElse(false)),
                initiator == null ? null : nicknameOf(initiator),
                initiator == null ? "" : avatarOf(initiator),
                g.getPickupNo(), pickup.map(PickupQueryPort.PickupBrief::name).orElse(""),
                nz(g.getOriginPriceAmount()), nz(g.getGroupPriceAmount()),
                minCount, joinedCount,
                // 「差几人」由后端算：它是成团规则的一部分，端上再算一遍迟早分叉
                joinedCount >= minCount, Math.max(0, minCount - joinedCount),
                nz(UtcTime.millis(g.getEndAt())), members(g.getGroupNo()),
                joined, owner, g.getStatus(), neighbor,
                g.getActivityNo(),
                groupRulePort.activityName(g.getActivityNo()).orElse(null),
                mine == null ? null : mine.getSubOrderNo());
    }

    /** 我的参团行（付款成功才有）。没参团为 null */
    private MktGroupMember memberOf(String groupNo, String userNo) {
        return scoped(() -> memberMapper.selectOne(Wrappers.<MktGroupMember>lambdaQuery()
                .eq(MktGroupMember::getGroupNo, groupNo)
                .eq(MktGroupMember::getUserNo, userNo)
                .last("limit 1")));
    }

    /**
     * 发起人以外的人看到的取货地址（B13）。成团前谁都只到楼栋；成团后买家要参了团才给完整门牌 ——
     * 团列表与团详情免登录，只看成团状态等于把发起人住址公开。商家端、平台端要送货与处理纠纷，成团后照给。
     */
    private static String addressFor(MktGroupBuy g, boolean member, String address) {
        if (!MktGroupBuy.FORMED.equals(g.getStatus())) return maskAddress(address, "成团");
        boolean staff = SecurityUtils.currentUser().filter(u -> !u.isConsumer()).isPresent();
        return member || staff ? address : maskAddress(address, "参团");
    }

    /**
     * 「阳光里小区 3 幢 101」→「阳光里小区 3 幢（成团后显示门牌）」。
     * 地址是发起人手填的，写法不定：<b>认不出楼栋就整段不给</b>，不能原样返回。
     */
    private static String maskAddress(String address, String until) {
        if (address == null || address.isBlank()) {
            return "";
        }
        var building = BUILDING.matcher(address);
        return building.find() ? address.substring(0, building.end()) + "（" + until + "后显示门牌）" : until + "后显示地址";
    }

    /** 参团的邻居（展示用）。人数不多，一次查完即可 —— 团本来就是几十人的量级。 */
    private List<GroupVOs.MemberVO> members(String groupNo) {
        return scoped(() -> memberMapper.selectList(Wrappers.<MktGroupMember>lambdaQuery()
                        .eq(MktGroupMember::getGroupNo, groupNo)
                        .orderByAsc(MktGroupMember::getId))).stream()
                .map(mb -> new GroupVOs.MemberVO(avatarOf(mb.getUserNo()),
                        mb.getNickname() == null ? nicknameOf(mb.getUserNo()) : mb.getNickname()))
                .toList();
    }

    private String avatarOf(String userNo) {
        return userPort.find(userNo).map(UserQueryPort.UserBrief::avatar).orElse("");
    }

    public String nicknameOf(String userNo) {
        return userPort.find(userNo).map(UserQueryPort.UserBrief::nickname).orElse("邻居");
    }

    /**
     * 拼团是**公共内容**（分享出去的链接要能打开），不该被会话维度过滤。
     * 权限由方法内的显式判定负责。
     */
    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
