package ai.neargo.shop.member.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.member.dto.MemberVOs;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberSourceVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberSettingVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberStatsVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberStoreVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.entity.MbrMemberSource;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.entity.MbrMemberTag;
import ai.neargo.shop.member.entity.MbrSetting;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberSourceMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.mapper.MemberMappers.SettingMapper;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberPurchaseService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.user.PersonPort;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** 见 {@link MemberService}。 */
@Service
public class MemberServiceImpl implements MemberService {

    private static final Logger log = LoggerFactory.getLogger(MemberServiceImpl.class);

    private static final long DAY = 86_400_000L;
    private static final long D90 = 90 * DAY;

    private final MemberMapper memberMapper;
    private final MemberStoreMapper storeMapper;
    private final MemberSourceMapper sourceMapper;
    private final SettingMapper settingMapper;
    private final PersonPort personPort;
    private ai.neargo.shop.member.service.MemberScopeService scopeMembers;
    @org.springframework.beans.factory.annotation.Autowired
    public void setScopeMembers(ai.neargo.shop.member.service.MemberScopeService members){this.scopeMembers=members;}
    /** 范围会员是主路径的派生同步：范围表不在当前会员营销库时不同步，入会与认领不因此失败（T1.9）。 */
    private boolean scopeSyncOff(){return scopeMembers==null||!scopeMembers.available();}
    private void syncScope(MbrMember m,String store,String actor,String privateRemark){
        if(store==null||store.isBlank()||scopeSyncOff())return;
        // Old inserts rely on the database tenant default; use the persisted row, never guess a tenant.
        if(m.getTenantNo()==null){var persisted=memberMapper.selectById(m.getId());if(persisted==null||persisted.getTenantNo()==null)throw BizException.of(ErrorCode.CONFLICT);m.setTenantNo(persisted.getTenantNo());}
        // Missing historical store/identity must be handled before joining a write transaction;
        // catching a failed inner TransactionTemplate would leave the legacy transaction rollback-only.
        try{scopeMembers.scope(m.getTenantNo(),m.getEntityNo(),store);scopeMembers.identity(m.getTenantNo(),m.getPersonNo());}
        catch(BizException e){if(e.errorCode()==ErrorCode.NOT_FOUND){log.debug("[member-scope] legacy membership retained without unverified scope mapping");return;}throw e;}
        var scoped=scopeMembers.enroll(m.getTenantNo(),m.getEntityNo(),store,m.getPersonNo(),actor==null?"SYSTEM":actor,privateRemark);
        scopeMembers.linkLegacy(m.getTenantNo(),m.getMemberNo(),scoped.scopeMemberNo(),store,actor==null?"SYSTEM":actor);
    }

    /** 详情页要显示他身上的标签。同域直接依赖，不必绕 Port */
    private final ai.neargo.shop.member.service.MemberTagService tagService;

    /** 券包/会员卡上要显示店名 —— 号对顾客没有意义 */
    private final ai.neargo.shop.spi.user.MerchantQueryPort merchantPort;
    /*
     * 惰性取：会员域不该因为归因域没装配而整个起不来 ——
     * 取不到时来源退回 ORDER（少一个来源），而不是入不了会（少一个会员）。
     */
    private final org.springframework.beans.factory.ObjectProvider<
            ai.neargo.shop.spi.marketing.AttributionPort> attributionPort;

    /** 按标签筛人要读关系表。判 tagNo 存不存在是标签服务的事，这里只做交集 */
    private final ai.neargo.shop.member.mapper.MemberMappers.MemberTagMapper memberTagMapper;
    /** 分层口径的唯一来源：下单即时算与每日重算读同一份，见 {@code LevelPolicy} */
    private final ai.neargo.shop.member.service.MemberLevelService levelService;
    /** 目前只有一个租户，付款、退款事件里不带它 */
    private static final String TENANT = "MAIN";
    /** 权益等级：单数、消费一变就重新定级 */
    private final MemberGradeService grades;
    private final ReachAttribution reachAttribution;
    private final MemberPurchaseService purchases;
    private final ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper reachLogMapper;

    public MemberServiceImpl(MemberMapper memberMapper, MemberStoreMapper storeMapper,
                             MemberSourceMapper sourceMapper, SettingMapper settingMapper,
                             PersonPort personPort,
                             ai.neargo.shop.member.service.MemberTagService tagService,
                             ai.neargo.shop.member.mapper.MemberMappers.MemberTagMapper
                                     memberTagMapper,
                             ai.neargo.shop.spi.user.MerchantQueryPort merchantPort,
                             org.springframework.beans.factory.ObjectProvider<
                                     ai.neargo.shop.spi.marketing.AttributionPort> attributionPort,
                             ai.neargo.shop.member.service.MemberLevelService levelService,
                             MemberGradeService grades,
                             ReachAttribution reachAttribution,
                             ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper reachLogMapper,
                             MemberPurchaseService purchases) {
        this.purchases = purchases;
        this.grades = grades;
        this.reachAttribution = reachAttribution;
        this.reachLogMapper = reachLogMapper;
        this.attributionPort = attributionPort;
        this.levelService = levelService;
        this.memberTagMapper = memberTagMapper;
        this.merchantPort = merchantPort;
        this.memberMapper = memberMapper;
        this.storeMapper = storeMapper;
        this.sourceMapper = sourceMapper;
        this.settingMapper = settingMapper;
        this.personPort = personPort;
        this.tagService = tagService;
    }

    // ---------------------------------------------------------------- 写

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
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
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
        if (subOrderNo != null && alreadyCounted(entityNo, subOrderNo)) {
            return;   // 幂等：支付回调会重发
        }

        MbrMember m = find(entityNo, personNo).orElse(null);
        boolean fresh = m == null;
        /*
         * **他是怎么来的，与他做了什么，是两件事。**
         *
         * 此前所有下单入会的人来源一律记 ORDER，于是「扫了店门口那张贴纸才来的」
         * 这件事在会员档案里查不到 —— {@code SOURCE_SCAN} 这个常量声明了却<b>从没有人写过</b>。
         * 后果很具体：贴纸带来的人全部算成「下单来的」，那批物料的效果永远是 0，
         * 而商家据此判断还要不要继续印。
         *
         * 判据用现成的归因，不另开一套：{@code attributedMerchant} 只在
         * <b>来源是店铺码且还在窗口期内</b>时给出商家号 —— 正是「扫码进来的」。
         */
        boolean byScan = fresh && scannedInto(userNo, entityNo);
        if (fresh) {
            m = create(entityNo, personNo,
                    byScan ? MbrMember.SOURCE_SCAN : MbrMember.SOURCE_ORDER, storeNo, paidAt);
        }
        // 事件会晚到：最近取晚的、首次取早的
        m.setLastOrderAt(m.getLastOrderAt() == null ? paidAt : Math.max(m.getLastOrderAt(), paidAt));
        m.setFirstOrderAt(m.getFirstOrderAt() == null ? paidAt : Math.min(m.getFirstOrderAt(), paidAt));
        m.setOrderCount(nz(m.getOrderCount()) + 1);
        m.setTotalSpentMinor(nz(m.getTotalSpentMinor()) + amountMinor);
        if (paidAt >= System.currentTimeMillis() - D90) {
            m.setD90OrderCount(nz(m.getD90OrderCount()) + 1);
            m.setD90SpentMinor(nz(m.getD90SpentMinor()) + amountMinor);
        }
        m.setLevel(levelService.policy().levelOf(m.getD90OrderCount(), m.getLastOrderAt(),
                System.currentTimeMillis()));
        if (memberMapper.updateById(m) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);   // 同一个人的另一单刚改过，事件会重投
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());

        syncScope(m,storeNo,"SYSTEM",null);
        applyStore(m, storeNo, amountMinor, paidAt, fresh);
        if (byScan) {
            /*
             * 扫码那一下单独记一行，且它才是 isFirst。
             * 明细是**事件流水**：下单这件事照记（下面那行），但首次触点是扫码。
             * 合成一行的话，要么丢掉「扫过码」，要么把订单号挂到扫码事件上 ——
             * 后者会让按 refNo 判重的幂等把两件事当成一件。
             */
            recordSource(m, MbrMember.SOURCE_SCAN, storeNo, true, paidAt,
                    null, null, null, null, null);
        }
        // 下单这行的 refNo 是子订单号，幂等靠它 —— 所以它必须留着，且只有它带 refNo
        recordSource(m, MbrMember.SOURCE_ORDER, storeNo, fresh && !byScan, paidAt,
                null, null, null, null, subOrderNo);
        // 触达成单（AC-12/13/14）。放在幂等判重之后：支付回调重发不会把一单记两次
        if (!fresh) {
            reachAttribution.onOrdered(entityNo, m.getMemberNo(), subOrderNo, amountMinor, paidAt);
        }
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public boolean onOrderRefunded(String refundNo, String subOrderNo, String entityNo, long amountMinor,
                                   boolean orderVoided) {
        // 绕开数据域的理由同 onOrderPaid：退款可能由买家、店员或任务触发
        return DataScopeContext.executeWithoutScope(() ->
                doOnOrderRefunded(refundNo, subOrderNo, entityNo, amountMinor, orderVoided));
    }

    private boolean doOnOrderRefunded(String refundNo, String subOrderNo, String entityNo, long amountMinor,
                                      boolean orderVoided) {
        MbrMemberSource paid = sourceMapper.selectOne(Wrappers.<MbrMemberSource>lambdaQuery()
                .eq(MbrMemberSource::getEntityNo, entityNo)
                .eq(MbrMemberSource::getRefNo, subOrderNo)
                .eq(MbrMemberSource::getSourceType, MbrMember.SOURCE_ORDER));
        if (paid == null) {
            return false;   // 这一单没计进过会员，没加过的不能减
        }
        // 先锁会员行再判重：同一笔退款的两次通知在这里排队
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, paid.getMemberNo()).last("FOR UPDATE"));
        if (alreadyCounted(entityNo, refundNo)) {
            return false;
        }
        int orders = orderVoided ? 1 : 0;
        long now = System.currentTimeMillis();
        boolean recent = paid.getOccurredAt() >= now - D90;
        m.setOrderCount(m.getOrderCount() - orders);
        m.setTotalSpentMinor(m.getTotalSpentMinor() - amountMinor);
        if (recent) {
            // 近 90 天单数每天按窗口重算，可能已经比累计小
            m.setD90OrderCount(Math.max(nz(m.getD90OrderCount()) - orders, 0));
            m.setD90SpentMinor(Math.max(nz(m.getD90SpentMinor()) - amountMinor, 0));
        }
        m.setLevel(levelService.policy().levelOf(nz(m.getD90OrderCount()), m.getLastOrderAt(), now));
        if (memberMapper.updateById(m) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());
        refundStore(m, paid.getStoreNo(), orders, amountMinor, recent, now);
        recordSource(m, orderVoided ? MbrMemberSource.ORDER_VOID : MbrMemberSource.REFUND, paid.getStoreNo(), false,
                paid.getOccurredAt(), null, null, null, null, refundNo);
        reachAttribution.onRefunded(entityNo, subOrderNo, amountMinor, orderVoided);
        return true;
    }

    private void refundStore(MbrMember m, String storeNo, int orders, long amountMinor, boolean recent, long now) {
        if (storeNo == null || storeNo.isBlank()) {
            return;
        }
        MbrMemberStore s = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getMemberNo, m.getMemberNo())
                .eq(MbrMemberStore::getStoreNo, storeNo).last("FOR UPDATE"));
        s.setOrderCount(s.getOrderCount() - orders);
        s.setTotalSpentMinor(s.getTotalSpentMinor() - amountMinor);
        if (recent) {
            s.setD90OrderCount(Math.max(nz(s.getD90OrderCount()) - orders, 0));
            s.setD90SpentMinor(Math.max(nz(s.getD90SpentMinor()) - amountMinor, 0));
        }
        s.setLevel(levelService.policy().levelOf(nz(s.getD90OrderCount()), s.getLastOrderAt(), now));
        if (storeMapper.updateById(s) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember join(String entityNo, String personNo, String storeNo) {
        if (personNo == null || personNo.isBlank()) {
            // 端上据此弹一次手机号授权 —— 这不是报错，是引导
            throw BizException.of(ErrorCode.MEMBER_PHONE_REQUIRED);
        }
        Optional<MbrMember> exist = find(entityNo, personNo);
        if (exist.isPresent()) {
            syncScope(exist.get(),storeNo,"SYSTEM",null);
            return exist.get();     // 重复点「加入」是常态，不该报错
        }
        long now = System.currentTimeMillis();
        MbrMember m = create(entityNo, personNo, MbrMember.SOURCE_SEARCH, storeNo, now);
        recordSource(m, MbrMember.SOURCE_SEARCH, storeNo, true, now, null, null, null, null, null);
        syncScope(m,storeNo,"SYSTEM",null);
        return m;
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember enroll(String entityNo, String phone, String remark, List<String> tagNos,
                            String storeNo, String operatorNo) {
        if (phone == null || phone.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 人档以手机号为准：本人还没注册也照样有一份，这正是线索能落地的原因
        var person = personPort.resolveOrCreateByPhone(phone);
        boolean registered = person.userNo() != null && !person.userNo().isBlank();

        MbrMember m = find(entityNo, person.personNo()).orElse(null);
        long now = System.currentTimeMillis();
        if (m == null) {
            m = create(entityNo, person.personNo(), MbrMember.SOURCE_MANUAL, storeNo, now);
            /*
             * 本人还没绑账号 = 线索。**不可触达、不进受众** ——
             * 录入手机号不等于拿到推送许可，这条是合规边界，不是产品取舍。
             */
            m.setStatus(registered ? MbrMember.ACTIVE : MbrMember.LEAD);
            recordSource(m, MbrMember.SOURCE_MANUAL, storeNo, true, now,
                    null, null, null, operatorNo, null);
        }
        // 已存在就把备注并进去，不报错 —— 店员重复录入是常态
        if (remark != null && !remark.isBlank()) {
            m.setRemark(remark.trim());
        }
        memberMapper.updateById(m);
        if (tagNos != null && !tagNos.isEmpty()) {
            tagService.tag(entityNo, List.of(m.getMemberNo()), tagNos, List.of(), operatorNo);
        }
        syncScope(m,storeNo,operatorNo,remark);
        return m;
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public int claimByPerson(String personNo) {
        if (personNo == null || personNo.isBlank()) {
            return 0;
        }
        // 同 onOrderPaid：这一刻的会话是刚登录的买家（SELF），而这张表按 entity_no 登记
        return DataScopeContext.executeWithoutScope(() -> doClaimByPerson(personNo));
    }

    private int doClaimByPerson(String personNo) {
        List<MbrMember> leads = memberMapper.selectList(MemberRows.everyScope()
                .eq(MbrMember::getPersonNo, personNo)
                .eq(MbrMember::getStatus, MbrMember.LEAD));
        long now = System.currentTimeMillis();
        for (MbrMember m : leads) {
            m.setStatus(MbrMember.ACTIVE);
            m.setClaimedAt(now);
            memberMapper.updateById(m);
        }
        if(!leads.isEmpty()&&!scopeSyncOff())leads.stream().map(MbrMember::getTenantNo).filter(java.util.Objects::nonNull).distinct().forEach(tenant->scopeMembers.claim(tenant,personNo));
        if (!leads.isEmpty()) {
            log.info("[member] 人档 {} 绑定账号，{} 条线索会员转正", personNo, leads.size());
        }
        return leads.size();
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public MbrMember patch(String entityNo, String memberNo, String remark, String status) {
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo).last("limit 1"));
        if (m == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (remark != null) {
            m.setRemark(remark.isBlank() ? null : remark.trim());
        }
        if (status != null && (MbrMember.ACTIVE.equals(status) || MbrMember.BLOCKED.equals(status))) {
            // 线索不能被改成 ACTIVE：转正只能由本人绑定账号触发，不能由商家点一下完成
            if (!MbrMember.LEAD.equals(m.getStatus())) {
                m.setStatus(status);
            }
        }
        memberMapper.update(null, MemberRows.updateEveryScope()
                .eq(MbrMember::getMemberNo, memberNo)
                // 显式 set：updateById 默认跳过 null，清空备注那一下会静默失败
                .set(MbrMember::getRemark, m.getRemark())
                .set(MbrMember::getStatus, m.getStatus())
                // 条件更新不走审计填充：不显式写，updated_at 不动，收银机增量快照就漏掉这次改动
                .set(MbrMember::getUpdatedAt, java.time.LocalDateTime.now()));
        return m;
    }

    // ---------------------------------------------------------------- 读

    @Override
    public List<MemberService.Suggestion> suggest(String entityNo,String keyword){
        boolean phone=keyword.matches("[0-9]+");
        var result=new java.util.ArrayList<MemberService.Suggestion>();Long after=null;
        do{
            var q=MemberRows.ofEntity(entityNo)
                    .gt(after!=null,MbrMember::getId,after).like(!phone,MbrMember::getRemark,keyword)
                    .orderByAsc(MbrMember::getId).last("LIMIT 200");
            var batch=memberMapper.selectList(q);if(batch.isEmpty())break;
            var people=personPort.matchPhones(batch.stream().map(MbrMember::getPersonNo).distinct().toList(),phone?keyword:null)
                    .stream().collect(java.util.stream.Collectors.toMap(PersonPort.PersonView::personNo,p->p));
            for(var m:batch){var p=people.get(m.getPersonNo());if(p!=null){result.add(new MemberService.Suggestion(m.getMemberNo(),m.getRemark(),m.getStatus(),p));if(result.size()==20)return result;}}
            after=batch.getLast().getId();if(batch.size()<200)break;
        }while(true);
        return result;
    }

    @Override
    public PageData<MemberVO> list(String entityNo, MemberQuery q) {
        LambdaQueryWrapper<MbrMember> w = baseQuery(entityNo, q);
        // 沉睡的排最前：那是店主唯一能立刻行动的信号，埋在列表底部等于没有
        w.last("order by case when level = 'SLEEPING' then 0 else 1 end, last_order_at desc");

        long pageNo = Math.max(q.page(), 1);
        long size = q.size() <= 0 ? 20 : Math.min(q.size(), 100);
        Page<MbrMember> page = memberMapper.selectPage(Page.of(pageNo, size), w);
        List<MemberVO> rows = withTagNames(entityNo,
                page.getRecords().stream().map(m -> vo(m, q.storeNo())).toList());
        return PageData.of(rows, page.getTotal(), pageNo, size);
    }

    /**
     * 名单卡片上的标签名：一页一次查询，不逐行。只列在用的商家标签 ——
     * 停用或已合并的名字会让商家以为那个标签还在起作用。
     */
    private List<MemberVO> withTagNames(String entityNo, List<MemberVO> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        java.util.Map<String, String> names = new java.util.HashMap<>();
        tagService.tags(entityNo).stream()
                .filter(t -> ai.neargo.shop.member.entity.MbrTag.MCH.equals(t.tagType())
                        && ai.neargo.shop.member.entity.MbrTag.ACTIVE.equals(t.status()))
                .forEach(t -> names.put(t.tagNo(), t.name()));
        java.util.Map<String, List<String>> byMember = new java.util.HashMap<>();
        memberTagMapper.selectList(Wrappers.<MbrMemberTag>lambdaQuery()
                        .eq(MbrMemberTag::getEntityNo, entityNo)
                        .in(MbrMemberTag::getMemberNo, rows.stream().map(MemberVO::memberNo).toList())
                        .orderByAsc(MbrMemberTag::getTaggedAt))
                .forEach(r -> {
                    String n = names.get(r.getTagNo());
                    if (n != null) {
                        byMember.computeIfAbsent(r.getMemberNo(), k -> new java.util.ArrayList<>()).add(n);
                    }
                });
        return rows.stream().map(v -> v.withTags(byMember.getOrDefault(v.memberNo(), List.of()))).toList();
    }

    @Override
    public List<MemberVOs.MyMembershipVO> myMemberships(String userNo) {
        /*
         * 绕开数据域：这一刻的会话是买家（SELF），而 mbr_member 按 entity_no 登记。
         * 不绕的话查出来恒为空 —— 顾客会看到「你不是任何一家店的会员」，
         * 而他明明刚在三家店买过东西。
         */
        return DataScopeContext.executeWithoutScope(() -> {
            String personNo = personPort.findByUser(userNo)
                    .map(PersonPort.PersonView::personNo).orElse(null);
            if (personNo == null) {
                return List.<MemberVOs.MyMembershipVO>of();
            }
            return memberMapper.selectList(MemberRows.entityRows()
                            .eq(MbrMember::getPersonNo, personNo)
                            .eq(MbrMember::getStatus, MbrMember.ACTIVE))
                    .stream()
                    .map(m -> new MemberVOs.MyMembershipVO(m.getEntityNo(),
                            merchantPort.find(m.getEntityNo())
                                    .map(x -> x.merchantName()).orElse(m.getEntityNo()),
                            m.getLevel(), nz(m.getOrderCount()), nz(m.getTotalSpentMinor()),
                            nz(m.getReachOptOut()) == 1, nz(m.getJoinedAt())))
                    .toList();
        });
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setReachOptOutByUser(String userNo, String entityNo, boolean optOut) {
        /*
         * **按 userNo 反查会员号，不接受端上传来的 memberNo**：
         * 会员号可猜，收下就等于「谁都能替别人退订」——
         * 而退订这件事一旦能被别人代劳，它就不再是承诺。
         */
        DataScopeContext.executeWithoutScope(() -> {
            String personNo = personPort.findByUser(userNo)
                    .map(PersonPort.PersonView::personNo).orElse(null);
            if (personNo == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                    .eq(MbrMember::getPersonNo, personNo).last("limit 1"));
            if (m == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            memberMapper.update(null, MemberRows.updateEveryScope()
                    .eq(MbrMember::getId, m.getId())
                    .set(MbrMember::getReachOptOut, optOut ? 1 : 0));
            log.info("[member] 用户 {} 把 {} 的消息开关改为 {}", userNo, entityNo,
                    optOut ? "关" : "开");
            return null;
        });
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void setReachOptOut(String entityNo, String memberNo, boolean optOut) {
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo).last("limit 1"));
        if (m == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        /*
         * 用 lambdaUpdate 显式 set，不用 updateById：后者跳过 null 之外还有一层坑 ——
         * 这一列是 tinyint，从 1 改回 0 是「关掉退订」，那正是本人重新订阅的动作，
         * 不能因为「0 看起来像空值」而被跳过。
         */
        memberMapper.update(null, MemberRows.updateEveryScope()
                .eq(MbrMember::getId, m.getId())
                .set(MbrMember::getReachOptOut, optOut ? 1 : 0));
        log.info("[member] {} 的消息开关改为 {}", memberNo, optOut ? "关" : "开");
    }

    @Override
    public List<String> match(String entityNo, MemberQuery q) {
        return memberMapper.selectList(baseQuery(entityNo, q)).stream()
                .map(MbrMember::getMemberNo).toList();
    }

    @Override
    public List<String> matchReachable(String entityNo, MemberQuery q) {
        return memberMapper.selectList(baseQuery(entityNo, q)).stream()
                .filter(MbrMember::reachable).map(MbrMember::getMemberNo).toList();
    }

    /**
     * 筛选条件 → 查询。<b>列表、人群试算、发放共用这一处</b> ——
     * 三处各写一遍，同一群人会算出三个数，而商家分不清哪个对。
     *
     * <p><b>按门店筛时走的是门店行</b>（{@code mbr_store_profile}）：
     * 「南门店的沉睡老客」问的是他在南门店的往来，不是他在整个主体的往来。
     */
    private LambdaQueryWrapper<MbrMember> baseQuery(String entityNo, MemberQuery q) {
        boolean storeScoped = q.storeNo() != null && !q.storeNo().isBlank();
        Long idleBefore = q.idleDays() == null ? null : System.currentTimeMillis()
                - java.util.concurrent.TimeUnit.DAYS.toMillis(q.idleDays());
        LambdaQueryWrapper<MbrMember> w = MemberRows.ofEntity(entityNo)
                .eq(q.status() != null, MbrMember::getStatus, q.status())
                // 门店口径下 level 由门店行判（见下），主表这条只在按主体时生效
                .eq(q.level() != null && (q.storeNo() == null || q.storeNo().isBlank()),
                        MbrMember::getLevel, q.level())
                .eq(q.source() != null, MbrMember::getSource, q.source())
                .le(idleBefore != null && !storeScoped, MbrMember::getLastOrderAt, idleBefore)
                .le(q.lastOrderBefore() != null, MbrMember::getLastOrderAt, q.lastOrderBefore())
                .ge(q.lastOrderAfter() != null, MbrMember::getLastOrderAt, q.lastOrderAfter())
                .ge(q.spentMin() != null, MbrMember::getTotalSpentMinor, q.spentMin())
                .le(q.spentMax() != null, MbrMember::getTotalSpentMinor, q.spentMax());

        /*
         * 按手机号找人：**必须是完整号**。
         * 前缀模糊查询会把会员库变成一本通讯录 —— 输入「138」就能翻出一屏人。
         * 完整号先经人档解析成 personNo，再按它精确匹配；号不存在时返回空页而不是报错。
         */
        if (q.phone() != null && !q.phone().isBlank()) {
            String personNo = personPort.resolveOrCreateByPhone(q.phone()).personNo();
            w.eq(MbrMember::getPersonNo, personNo);
        }
        /*
         * 标签取交集：选两个标签是「都要满足」。并集会算出比单选任何一个都大的人群 ——
         * 商家点第二个标签本意是收窄，人数反而涨了，没人看得懂。
         *
         * 用「按会员号分组、数够个数」而不是 N 次 in：标签少（每人最多十几个），
         * 一次取回来在内存里数比拼 N 个子查询清楚，也不用写 XML。
         */
        if (q.tagNos() != null && !q.tagNos().isEmpty()) {
            List<String> nos = memberTagMapper.selectList(Wrappers.<MbrMemberTag>lambdaQuery()
                            .eq(MbrMemberTag::getEntityNo, entityNo)
                            .in(MbrMemberTag::getTagNo, q.tagNos()))
                    .stream().collect(java.util.stream.Collectors.groupingBy(
                            MbrMemberTag::getMemberNo, java.util.stream.Collectors.counting()))
                    .entrySet().stream()
                    .filter(e -> e.getValue() >= q.tagNos().size())
                    .map(java.util.Map.Entry::getKey).toList();
            w.in(MbrMember::getMemberNo, nos.isEmpty() ? List.of("__none__") : nos);
        }

        /*
         * 某次触达的结果（AC-17：效果页「没来的存人群 / 下单的打标签」）。
         * 按批次号取明细行 —— 这批人是那一刻发出去的名单，不随人群后来的条件变。
         */
        if (q.reachTaskNo() != null && !q.reachTaskNo().isBlank()) {
            String outcome = q.reachOutcome();
            List<String> nos = reachLogMapper.selectList(Wrappers.<MbrReachLog>lambdaQuery()
                            .eq(MbrReachLog::getEntityNo, entityNo)
                            .eq(MbrReachLog::getTaskNo, q.reachTaskNo())
                            .eq(MbrReachLog::getOutcome, "SENT")
                            .isNotNull(MemberQuery.REACH_ORDERED.equals(outcome), MbrReachLog::getOrderedAt)
                            .isNotNull(MemberQuery.REACH_OPENED.equals(outcome), MbrReachLog::getOpenedAt)
                            .isNull(MemberQuery.REACH_NOT_OPENED.equals(outcome), MbrReachLog::getOpenedAt))
                    .stream().map(MbrReachLog::getMemberNo).distinct().toList();
            w.in(MbrMember::getMemberNo, nos.isEmpty() ? List.of("__none__") : nos);
        }

        /*
         * 门店口径：先按门店行筛出人，再用他们的会员号收窄主表查询。
         * 门店行里没有身份字段（状态、来源、标签都在主表），所以两边各筛各的那部分。
         */
        if (q.storeNo() != null && !q.storeNo().isBlank()) {
            var storeRows = storeMapper.selectList(Wrappers.<MbrMemberStore>lambdaQuery()
                    .eq(MbrMemberStore::getEntityNo, entityNo)
                    .eq(MbrMemberStore::getStoreNo, q.storeNo())
                    .eq(q.level() != null, MbrMemberStore::getLevel, q.level())
                    .le(idleBefore != null, MbrMemberStore::getLastOrderAt, idleBefore)
                    .le(q.lastOrderBefore() != null, MbrMemberStore::getLastOrderAt, q.lastOrderBefore())
                    .ge(q.lastOrderAfter() != null, MbrMemberStore::getLastOrderAt, q.lastOrderAfter()));
            List<String> nos = new java.util.ArrayList<>(storeRows.stream().map(MbrMemberStore::getMemberNo).toList());
            /*
             * 门店行只在这家店下过单之后才写（applyStore）。在本店录入、还没消费的会员（含线索）
             * 没有门店行，却是本店的人：按「首次归属门店」补进来（2026-11-24 v2：柜台建了会员，名单里没有）。
             * 只在没有门店行专属条件（门店等级、沉睡、下单时间）时补 —— 那些条件对没下过单的人恒不成立。
             */
            boolean storeRowOnlyFilters = q.level() != null || idleBefore != null
                    || q.lastOrderBefore() != null || q.lastOrderAfter() != null;
            if (!storeRowOnlyFilters) {
                memberMapper.selectList(MemberRows.ofEntity(entityNo)
                                .select(MbrMember::getMemberNo)
                                .eq(MbrMember::getFirstStoreNo, q.storeNo()))
                        .forEach(m -> { if (!nos.contains(m.getMemberNo())) nos.add(m.getMemberNo()); });
            }
            // 一个都没有时给一个不可能命中的值，否则 in() 空集合会被 MyBatis-Plus 忽略掉，
            // 变成「整个主体的会员」—— 那正好是反的
            w.in(MbrMember::getMemberNo, nos.isEmpty() ? List.of("__none__") : nos);
        }
        return w;
    }

    @Override
    public MemberStatsVO stats(String entityNo, String storeNo) {
        /*
         * 按门店经营时，四个数字要按门店行算 —— 「新客」的含义随之变成
         * **对这家店第一次买**（在别的店买过也算）。这正是十公里外那家店要的判断，
         * 而按主体口径下那个人会被算成熟客、漏在新客活动之外。
         */
        if (storeNo != null && !storeNo.isBlank()) {
            return storeStats(entityNo, storeNo);
        }
        List<MbrMember> all = memberMapper.selectList(MemberRows.ofEntity(entityNo));
        long monthStart = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        int neu = 0;
        int regular = 0;
        int loyal = 0;
        int sleeping = 0;
        int reachable = 0;
        int newThisMonth = 0;
        for (MbrMember m : all) {
            switch (nzs(m.getLevel())) {
                case MbrMember.LEVEL_REGULAR -> regular++;
                case MbrMember.LEVEL_LOYAL -> loyal++;
                case MbrMember.LEVEL_SLEEPING -> sleeping++;
                default -> neu++;
            }
            if (m.reachable()) {
                reachable++;
            }
            if (nz(m.getJoinedAt()) >= monthStart) {
                newThisMonth++;
            }
        }
        return new MemberStatsVO(neu, regular, loyal, sleeping, reachable, newThisMonth,
                purchases.unlinkedBuyers(entityNo, null), levelComputedAt());
    }

    /** 门店口径的四个数字。可触达与本月新增仍按人算 —— 那两个与门店无关 */
    private MemberStatsVO storeStats(String entityNo, String storeNo) {
        List<MbrMemberStore> rows = storeMapper.selectList(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getEntityNo, entityNo)
                .eq(MbrMemberStore::getStoreNo, storeNo));
        int neu = 0;
        int regular = 0;
        int loyal = 0;
        int sleeping = 0;
        for (MbrMemberStore r : rows) {
            switch (nzs(r.getLevel())) {
                case MbrMember.LEVEL_REGULAR -> regular++;
                case MbrMember.LEVEL_LOYAL -> loyal++;
                case MbrMember.LEVEL_SLEEPING -> sleeping++;
                default -> neu++;
            }
        }
        long monthStart = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        int reachable = 0;
        int newThisMonth = 0;
        for (MbrMemberStore r : rows) {
            MbrMember m = memberMapper.selectOne(MemberRows.everyScope()
                    .eq(MbrMember::getMemberNo, r.getMemberNo()).last("limit 1"));
            if (m == null) {
                continue;
            }
            if (m.reachable()) {
                reachable++;
            }
            if (nz(m.getJoinedAt()) >= monthStart) {
                newThisMonth++;
            }
        }
        return new MemberStatsVO(neu, regular, loyal, sleeping, reachable, newThisMonth,
                purchases.unlinkedBuyers(entityNo, storeNo), levelComputedAt());
    }

    @Override
    public MemberSettingVO settings(String tenantNo, String entityNo) {
        MbrSetting s = settingRow(entityNo);
        return settingVO(tenantNo, entityNo,
                s == null || s.getMemberScope() == null ? MbrSetting.ENTITY : s.getMemberScope(),
                s == null || s.getAutoJoinOnOrder() == null || s.getAutoJoinOnOrder() == 1);
    }

    @Override
    @Transactional(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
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

    @Override
    public Optional<MemberDetailVO> detail(String entityNo, String memberNo) {
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo).last("limit 1"));
        if (m == null) {
            return Optional.empty();
        }
        List<MemberStoreVO> stores = storeMapper.selectList(Wrappers.<MbrMemberStore>lambdaQuery()
                        .eq(MbrMemberStore::getMemberNo, memberNo)
                        .orderByDesc(MbrMemberStore::getLastOrderAt)).stream()
                .map(s -> new MemberStoreVO(s.getStoreNo(), s.getOrderCount(),
                        s.getTotalSpentMinor(), s.getLastOrderAt(), nz(s.getIsFirstStore()) == 1))
                .toList();
        List<MemberSourceVO> sources = sourceMapper.selectList(Wrappers.<MbrMemberSource>lambdaQuery()
                        .eq(MbrMemberSource::getMemberNo, memberNo)
                        .notIn(MbrMemberSource::getSourceType, MbrMemberSource.REFUND, MbrMemberSource.ORDER_VOID)
                        .orderByDesc(MbrMemberSource::getOccurredAt)).stream()
                .map(s -> new MemberSourceVO(s.getSourceType(), s.getStoreNo(), s.getLinkNo(),
                        s.getInviterUserNo(), s.getInviterRole(), s.getOperatorNo(),
                        s.getActivityNo(), nz(s.getIsFirst()) == 1, nz(s.getOccurredAt())))
                .toList();
        MbrReachLog last = reachLogMapper.selectOne(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getEntityNo, entityNo)
                .eq(MbrReachLog::getMemberNo, memberNo)
                .isNotNull(MbrReachLog::getSentAt)
                .orderByDesc(MbrReachLog::getSentAt)
                .last("limit 1"));
        return Optional.of(new MemberDetailVO(vo(m), stores, sources,
                tagService.tagsOf(entityNo, memberNo),
                last == null ? null : new ai.neargo.shop.member.dto.MemberVOs.LastReach(last.getTaskNo(),
                        last.getScene(), nz(last.getSentAt()), last.getOpenedAt(), last.getOrderedAt()),
                m.getGradeCode(), m.getLevelRuleVersionNo()));
    }

    @Override
    public Optional<MbrMember> find(String entityNo, String personNo) {
        return Optional.ofNullable(memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getPersonNo, personNo).last("limit 1")));
    }

    // ---------------------------------------------------------------- 内部

    private MbrMember create(String entityNo, String personNo, String source,
                             String storeNo, long now) {
        MbrMember m = new MbrMember();
        m.setMemberNo(BizKey.next(BizKey.MEMBER));
        m.setScopeType(MemberRows.ENTITY);
        m.setScopeNo(entityNo);
        m.setEntityNo(entityNo);
        m.setPersonNo(personNo);
        // 有人档就是正式会员：人档以已验证手机号为准，线索态只在商家手工录入时出现（P2）
        m.setStatus(MbrMember.ACTIVE);
        m.setSource(source);
        m.setFirstStoreNo(storeNo);
        m.setOrderCount(0);
        m.setTotalSpentMinor(0L);
        m.setD90OrderCount(0);
        m.setD90SpentMinor(0L);
        m.setLevel(MbrMember.LEVEL_NEW);
        m.setReachOptOut(0);
        m.setJoinedAt(now);
        try {
            memberMapper.insert(m);
        } catch (DuplicateKeyException e) {
            // 并发：同一个人的两单同时回调。回读那一条，不报错
            return find(entityNo, personNo).orElseThrow(() -> e);
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());
        return m;
    }

    /**
     * 门店维度。<b>单店主体不写</b> —— 那一行等于主表的复制，读不到时回落主表即可。
     * 判据是「这家主体有没有第二家门店的会员往来」，由调用方传 storeNo 决定：
     * storeNo 为空（单店场景下端上不传）就跳过。
     */
    private void applyStore(MbrMember m, String storeNo, long amountMinor, long paidAt,
                            boolean firstEver) {
        if (storeNo == null || storeNo.isBlank()) {
            return;
        }
        String tenant = m.getTenantNo() != null ? m.getTenantNo() : memberMapper.selectById(m.getId()).getTenantNo();
        MbrMemberStore s = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getTenantNo, tenant)
                .eq(MbrMemberStore::getCustomerNo, m.getPersonNo())
                .eq(MbrMemberStore::getStoreNo, storeNo).last("FOR UPDATE"));
        boolean newProfile = s == null;
        if (newProfile) {
            s = new MbrMemberStore();
            s.setTenantNo(tenant);
            s.setStoreProfileNo(BizKey.next(BizKey.STORE_MEMBER_PROFILE));
            s.setCustomerNo(m.getPersonNo());
            s.setStoreNo(storeNo);
            s.setFirstSeenAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(paidAt), ZoneOffset.UTC));
        }
        if (s.getMemberNo() == null) {
            s.setMemberNo(m.getMemberNo());
            s.setEntityNo(m.getEntityNo());
            s.setIsFirstStore(firstEver ? 1 : 0);
        } else if (!s.getMemberNo().equals(m.getMemberNo()) || !m.getEntityNo().equals(s.getEntityNo())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        s.setFirstOrderAt(s.getFirstOrderAt() == null ? paidAt : Math.min(s.getFirstOrderAt(), paidAt));
        s.setLastOrderAt(s.getLastOrderAt() == null ? paidAt : Math.max(s.getLastOrderAt(), paidAt));
        s.setOrderCount(nz(s.getOrderCount()) + 1);
        s.setTotalSpentMinor(nz(s.getTotalSpentMinor()) + amountMinor);
        if (paidAt >= System.currentTimeMillis() - D90) {
            s.setD90OrderCount(nz(s.getD90OrderCount()) + 1);
            s.setD90SpentMinor(nz(s.getD90SpentMinor()) + amountMinor);
        }
        s.setLevel(levelService.policy().levelOf(s.getD90OrderCount(), s.getLastOrderAt(),
                System.currentTimeMillis()));
        if (newProfile) {
            storeMapper.insert(s);
        } else if (storeMapper.updateById(s) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /**
     * 这个人是<b>扫这家店的码</b>进来的吗。
     *
     * <p>用归因域现成的判据，不另开一套：{@code attributedMerchant} 只在来源是
     * 店铺码、且还在窗口期内时给出商家号。两处各算一遍的话，
     * 「会员来源」与「归因来源」迟早对不上，而两个数看起来都是对的。
     *
     * <p>取不到归因域（没装配）就当不是 —— 少标一个来源，不影响入会本身。
     */
    private boolean scannedInto(String userNo, String entityNo) {
        if (userNo == null || userNo.isBlank()) {
            return false;   // 没有账号就没有归因：这一单是人档口径的，不是用户口径的
        }
        var port = attributionPort.getIfAvailable();
        return port != null && entityNo != null && entityNo.equals(port.attributedMerchant(userNo));
    }

    private void recordSource(MbrMember m, String type, String storeNo, boolean first, long at,
                              String linkNo, String inviterUserNo, String inviterRole,
                              String operatorNo, String refNo) {
        MbrMemberSource row = new MbrMemberSource();
        row.setSourceNo(BizKey.next(BizKey.MEMBER_SOURCE));
        row.setMemberNo(m.getMemberNo());
        row.setEntityNo(m.getEntityNo());
        row.setSourceType(type);
        row.setStoreNo(storeNo);
        row.setLinkNo(linkNo);
        row.setInviterUserNo(inviterUserNo);
        row.setInviterRole(inviterRole);
        row.setOperatorNo(operatorNo);
        row.setRefNo(refNo);
        row.setIsFirst(first ? 1 : 0);
        row.setOccurredAt(at);
        sourceMapper.insert(row);
    }

    /**
     * 这一单是不是已经算过。
     *
     * <p>用来源明细当幂等台账：支付回调重发时，同一张子订单只该被算一次。
     * 单独建一张「已处理事件表」也行，但那是第二处需要维护的东西，
     * 而来源明细本来就要一行行留着。
     */
    private boolean alreadyCounted(String entityNo, String subOrderNo) {
        return sourceMapper.exists(Wrappers.<MbrMemberSource>lambdaQuery()
                .eq(MbrMemberSource::getEntityNo, entityNo)
                .eq(MbrMemberSource::getRefNo, subOrderNo));
    }

    /** 上一次每日重算的时刻；从没跑过为 null。会员页据此写「今天 03:00 按口径重算」 */
    private Long levelComputedAt() {
        var last = levelService.lastRun();
        return last == null ? null : last.at();
    }

    private MemberSettingVO settingVO(String tenantNo, String entityNo, String memberScope, boolean autoJoin) {
        var p = levelService.policy();
        var grade = grades.active(tenantNo, entityNo).orElse(null);
        List<GradeThreshold> thresholds = grade == null ? List.of() : grade.tiers();
        return new MemberSettingVO(memberScope, autoJoin,
                p.sleepDays(), p.loyalD90Orders(), p.regularD90Orders(), levelComputedAt(),
                grade == null ? null : grade.versionNo(), thresholds);
    }

    private MemberVO vo(MbrMember m) {
        return vo(m, null);
    }

    /**
     * @param storeNo 非空时，<b>数字与分层都取这家店的</b> ——
     *                按门店经营的商家看的是「他在我这家店买过几次」，
     *                而不是「他在这个主体买过几次」。这两个数在多店主体上差得很远
     */
    private MemberVO vo(MbrMember m, String storeNo) {
        java.util.Optional<PersonPort.PersonView> person = personPort.find(m.getPersonNo());
        String tail = person.map(PersonPort.PersonView::phoneTail).orElse(null);
        String masked = person.map(PersonPort.PersonView::phoneMasked).orElse(null);
        String level = m.getLevel();
        Integer orders = m.getOrderCount();
        Long spent = m.getTotalSpentMinor();
        Integer d90 = m.getD90OrderCount();
        Long last = m.getLastOrderAt();
        if (storeNo != null && !storeNo.isBlank()) {
            MbrMemberStore st = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                    .eq(MbrMemberStore::getMemberNo, m.getMemberNo())
                    .eq(MbrMemberStore::getStoreNo, storeNo).last("limit 1"));
            if (st != null) {
                level = st.getLevel();
                orders = st.getOrderCount();
                spent = st.getTotalSpentMinor();
                d90 = st.getD90OrderCount();
                last = st.getLastOrderAt();
            }
        }
        Integer days = last == null ? null : (int) ((System.currentTimeMillis() - last) / DAY);
        return new MemberVO(m.getMemberNo(), m.getPersonNo(), tail, masked, m.getStatus(), m.getSource(),
                level, m.getFirstStoreNo(), orders, spent, d90, last, days,
                nz(m.getReachOptOut()) == 1, m.getRemark(), nz(m.getJoinedAt()), List.of());
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static String nzs(String v) {
        return v == null ? "" : v;
    }
}
