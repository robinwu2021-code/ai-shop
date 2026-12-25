package ai.neargo.shop.member.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberSettingVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberStatsVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberSource;
import ai.neargo.shop.member.entity.MbrSetting;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.SettingMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberLevelService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.spi.marketing.AttributionPort.Acquisition;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 见 {@link MemberService}。这里只管事务边界、绕开数据域和收银付款退款的先后次序，活分在四处：
 * 档案 {@link MemberProfiles}、来源 {@link MemberSources}、汇总 {@link MemberTotals}、查询 {@link MemberQueries}。
 */
@Service
public class MemberServiceImpl implements MemberService {

    /** 目前只有一个租户，付款、退款事件里不带它 */
    private static final String TENANT = "MAIN";

    private final MemberMapper memberMapper;
    private final SettingMapper settingMapper;
    private final MemberLevelService levelService;
    private final MemberGradeService grades;
    private final ReachAttribution reachAttribution;
    private final MemberProfiles profiles;
    private final MemberSources sources;
    private final MemberTotals totals;
    private final MemberQueries queries;
    private final MemberTagService tagService;

    public MemberServiceImpl(MemberMapper memberMapper,
                             SettingMapper settingMapper,
                             MemberLevelService levelService,
                             MemberGradeService grades,
                             ReachAttribution reachAttribution,
                             MemberProfiles profiles,
                             MemberSources sources,
                             MemberTotals totals,
                             MemberQueries queries,
                             MemberTagService tagService) {
        this.memberMapper = memberMapper;
        this.settingMapper = settingMapper;
        this.levelService = levelService;
        this.grades = grades;
        this.reachAttribution = reachAttribution;
        this.profiles = profiles;
        this.sources = sources;
        this.totals = totals;
        this.queries = queries;
        this.tagService = tagService;
    }

    // ---------------------------------------------------------------- 付款与退款

    /**
     * 支付成功即入会。
     *
     * <p><b>整段绕开数据域</b>（{@code executeWithoutScope}）：这一刻的会话是<b>买家自己</b>
     * （SELF 维度），而 {@code mbr_*} 只按 {@code entity_no}（MERCHANT）登记 ——
     * 会员挂的是人档不是账号，这几张表上根本没有 user_no。
     * 数据域是 fail-closed 的：维度对不上时 handler 拼的是 {@code 1=0} 而不是放行，
     * 于是 <b>select 查不到、insert 之后的 update 影响 0 行</b>，
     * 而接口成功、日志干净、订单一切正常。商家要到两周后才会发现
     * 「买了这么多人，怎么会员只有几个」。
     */
    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void onOrderPaid(String subOrderNo, String userNo, String personNo,
                            String entityNo, String storeNo, long amountMinor, long paidAt) {
        DataScopeContext.executeWithoutScope(() ->
                doOnOrderPaid(subOrderNo, userNo, personNo, entityNo, storeNo, amountMinor, paidAt));
    }

    private void doOnOrderPaid(String subOrderNo, String userNo, String personNo,
                               String entityNo, String storeNo, long amountMinor, long paidAt) {
        if (personNo == null || personNo.isBlank()) {
            /*
             * 没有人档 = 他还没绑手机号。**这一单照常成立，只是不计进任何会员名单** ——
             * 会员必须有已验证手机号是准入规则，而交易永远优先于会员。
             * 商家会在会员页顶部看到「另有 N 位买家未绑手机号，未计入」，差额有解释。
             */
            return;
        }
        if (subOrderNo != null && sources.alreadyCounted(entityNo, subOrderNo)) {
            return;   // 幂等：支付回调会重发
        }

        MbrMember m = profiles.find(entityNo, personNo).orElse(null);
        boolean fresh = m == null;
        /*
         * **他是怎么来的，与他做了什么，是两件事。**
         *
         * 此前所有下单入会的人来源一律记 ORDER，于是「扫了店门口那张贴纸才来的」
         * 这件事在会员档案里查不到 —— {@code SOURCE_SCAN} 这个常量声明了却<b>从没有人写过</b>。
         * 后果很具体：贴纸带来的人全部算成「下单来的」，那批物料的效果永远是 0，
         * 而商家据此判断还要不要继续印。
         *
         * 判据用现成的归因，不另开一套：{@code attributedMerchants} 只在
         * <b>来源是店铺码且还在窗口期内</b>时给出商家号 —— 正是「扫码进来的」。
         */
        boolean byScan = fresh && sources.scannedInto(userNo, entityNo);
        Acquisition from = fresh ? sources.acquiredBy(userNo, entityNo, subOrderNo) : Acquisition.NONE;
        String first = byScan ? MbrMember.SOURCE_SCAN
                : from.inviterUserNo() != null ? MbrMember.SOURCE_SHARE : MbrMember.SOURCE_ORDER;
        boolean byOrder = MbrMember.SOURCE_ORDER.equals(first);
        if (fresh) {
            m = profiles.create(entityNo, personNo, first, storeNo, paidAt);
        }
        totals.addOrder(m, amountMinor, paidAt);
        if (memberMapper.updateById(m) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);   // 同一个人的另一单刚改过，事件会重投
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());

        profiles.syncScope(m, storeNo, "SYSTEM", null);
        totals.addStoreOrder(m, storeNo, amountMinor, paidAt, fresh);
        if (fresh && !byOrder) {
            /*
             * 扫码、别人分享那一下单独记一行，且它才是 isFirst。
             * 明细是**事件流水**：下单这件事照记（下面那行），但首次触点是扫码或分享。
             * 合成一行的话，要么丢掉「怎么来的」，要么把订单号挂到那件事上 ——
             * 后者会让按 refNo 判重的幂等把两件事当成一件。
             */
            sources.record(m, first, storeNo, true, paidAt, null, null, from);
        }
        // 下单这行的 refNo 是子订单号，幂等靠它 —— 所以它必须留着，且只有它带 refNo
        sources.record(m, MbrMember.SOURCE_ORDER, storeNo, fresh && byOrder, paidAt, null, subOrderNo,
                byOrder ? from : Acquisition.NONE);
        if (from.activityName() != null) {
            tagService.tagFromActivity(entityNo, m.getMemberNo(), from.activityName());
        }
        // 触达成单（AC-12/13/14）。放在幂等判重之后：支付回调重发不会把一单记两次
        if (!fresh) {
            reachAttribution.onOrdered(entityNo, m.getMemberNo(), subOrderNo, amountMinor, paidAt);
        }
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public boolean onOrderRefunded(String refundNo, String subOrderNo, String entityNo, long amountMinor,
                                   boolean orderVoided) {
        // 绕开数据域的理由同 onOrderPaid：退款可能由买家、店员或任务触发
        return DataScopeContext.executeWithoutScope(() ->
                doOnOrderRefunded(refundNo, subOrderNo, entityNo, amountMinor, orderVoided));
    }

    private boolean doOnOrderRefunded(String refundNo, String subOrderNo, String entityNo, long amountMinor,
                                      boolean orderVoided) {
        MbrMemberSource paid = sources.orderSource(entityNo, subOrderNo);
        if (paid == null) {
            return false;   // 这一单没计进过会员，没加过的不能减
        }
        // 先锁会员行再判重：同一笔退款的两次通知在这里排队
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, paid.getMemberNo()).last("FOR UPDATE"));
        if (sources.alreadyCounted(entityNo, refundNo)) {
            return false;
        }
        int orders = orderVoided ? 1 : 0;
        long now = System.currentTimeMillis();
        boolean recent = MemberTotals.recent(UtcTime.millis(paid.getOccurredAt()), now);
        totals.subtractOrder(m, orders, amountMinor, recent, now);
        if (memberMapper.updateById(m) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());
        totals.subtractStoreOrder(m, paid.getStoreNo(), orders, amountMinor, recent, now);
        sources.record(m, orderVoided ? MbrMemberSource.ORDER_VOID : MbrMemberSource.REFUND, paid.getStoreNo(), false,
                UtcTime.millis(paid.getOccurredAt()), null, refundNo);
        reachAttribution.onRefunded(entityNo, subOrderNo, amountMinor, orderVoided);
        return true;
    }

    // ---------------------------------------------------------------- 档案

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember join(String entityNo, String personNo, String storeNo) {
        return profiles.join(entityNo, personNo, storeNo);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember enroll(String entityNo, String phone, String remark, List<String> tagNos,
                            String storeNo, String operatorNo) {
        return profiles.enroll(entityNo, phone, remark, tagNos, storeNo, operatorNo);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public int claimByPerson(String personNo) {
        if (personNo == null || personNo.isBlank()) {
            return 0;
        }
        // 同 onOrderPaid：这一刻的会话是刚登录的买家（SELF），而这张表按 entity_no 登记
        return DataScopeContext.executeWithoutScope(() -> profiles.claimByPerson(personNo));
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember patch(String entityNo, String memberNo, String remark, String status) {
        return profiles.patch(entityNo, memberNo, remark, status);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setBirthday(String entityNo, String memberNo, String birthday) {
        profiles.setBirthday(entityNo, memberNo, birthday);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setBirthdayByUser(String userNo, String entityNo, String birthday) {
        // 会话是买家（SELF），会员表按主体登记
        DataScopeContext.executeWithoutScope(() -> profiles.setBirthdayByUser(userNo, entityNo, birthday));
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setReachOptOutByUser(String userNo, String entityNo, boolean optOut) {
        // 会话是买家（SELF），会员表按主体登记
        DataScopeContext.executeWithoutScope(() -> profiles.setReachOptOutByUser(userNo, entityNo, optOut));
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setReachOptOut(String entityNo, String memberNo, boolean optOut) {
        profiles.setReachOptOut(entityNo, memberNo, optOut);
    }

    @Override
    public Optional<MbrMember> find(String entityNo, String personNo) {
        return profiles.find(entityNo, personNo);
    }

    @Override
    public Optional<MbrMember> findByNo(String entityNo, String memberNo) {
        return DataScopeContext.executeWithoutScope(() -> Optional.ofNullable(memberMapper.selectOne(
                MemberRows.ofEntity(entityNo).eq(MbrMember::getMemberNo, memberNo))));
    }

    // ---------------------------------------------------------------- 读

    @Override
    public List<MemberService.Suggestion> suggest(String entityNo, String keyword) {
        return queries.suggest(entityNo, keyword);
    }

    @Override
    public PageData<MemberVO> list(String entityNo, MemberQuery q) {
        return queries.list(entityNo, q);
    }

    @Override
    public List<MemberVOs.MyMembershipVO> myMemberships(String userNo) {
        return queries.myMemberships(userNo);
    }

    @Override
    public List<String> match(String entityNo, MemberQuery q) {
        return queries.match(entityNo, q);
    }

    @Override
    public List<String> matchReachable(String entityNo, MemberQuery q) {
        return queries.matchReachable(entityNo, q);
    }

    @Override
    public Optional<MemberDetailVO> detail(String entityNo, String memberNo) {
        return queries.detail(entityNo, memberNo);
    }

    @Override
    public MemberStatsVO stats(String entityNo, String storeNo) {
        return totals.stats(entityNo, storeNo);
    }

    // ---------------------------------------------------------------- 经营口径设置

    @Override
    public MemberSettingVO settings(String tenantNo, String entityNo) {
        MbrSetting s = settingRow(entityNo);
        return settingVO(tenantNo, entityNo,
                s == null || s.getMemberScope() == null ? MbrSetting.ENTITY : s.getMemberScope(),
                s == null || s.getAutoJoinOnOrder() == null || s.getAutoJoinOnOrder() == 1);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MemberSettingVO saveSettings(String tenantNo, String entityNo, String memberScope,
                                        Boolean autoJoinOnOrder) {
        MbrSetting s = settingRow(entityNo);
        if (s == null) {
            s = new MbrSetting();
            s.setEntityNo(entityNo);
            s.setMemberScope(MbrSetting.ENTITY);
            s.setAutoJoinOnOrder(1);
            settingMapper.insert(s);
        }
        if (memberScope != null
                && (MbrSetting.ENTITY.equals(memberScope) || MbrSetting.STORE.equals(memberScope))) {
            s.setMemberScope(memberScope);
        }
        if (autoJoinOnOrder != null) {
            s.setAutoJoinOnOrder(autoJoinOnOrder ? 1 : 0);
        }
        settingMapper.updateById(s);
        return settingVO(tenantNo, entityNo, s.getMemberScope(), nz(s.getAutoJoinOnOrder()) == 1);
    }

    private MbrSetting settingRow(String entityNo) {
        return settingMapper.selectOne(Wrappers.<MbrSetting>lambdaQuery()
                .eq(MbrSetting::getEntityNo, entityNo).last("limit 1"));
    }

    private MemberSettingVO settingVO(String tenantNo, String entityNo, String memberScope, boolean autoJoin) {
        var p = levelService.policy();
        var grade = grades.active(tenantNo, entityNo).orElse(null);
        List<GradeThreshold> thresholds = grade == null ? List.of() : grade.tiers();
        return new MemberSettingVO(memberScope, autoJoin,
                p.sleepDays(), p.loyalD90Orders(), p.regularD90Orders(), totals.levelComputedAt(),
                grade == null ? null : grade.versionNo(), thresholds);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
