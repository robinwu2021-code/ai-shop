package ai.neargo.shop.member.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs;
import ai.neargo.shop.member.dto.MemberVOs.GradeRuleVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.entity.MbrMemberTag;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.entity.MbrTag;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberTagMapper;
import ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** 会员的读：名单、匹配、详情、他的会员卡。不起事务。 */
@Component
class MemberQueries {

    private static final long DAY = 86_400_000L;

    private final MemberMapper memberMapper;
    private final MemberStoreMapper storeMapper;
    private final MemberTagMapper memberTagMapper;
    private final ReachLogMapper reachLogMapper;
    private final PersonPort personPort;
    private final MerchantQueryPort merchantPort;
    private final MemberTagService tagService;
    private final MemberSources sources;
    private final MemberTotals totals;
    private final MemberGradeService grades;

    MemberQueries(MemberMapper memberMapper,
                  MemberStoreMapper storeMapper,
                  MemberTagMapper memberTagMapper,
                  ReachLogMapper reachLogMapper,
                  PersonPort personPort,
                  MerchantQueryPort merchantPort,
                  MemberTagService tagService,
                  MemberSources sources,
                  MemberTotals totals,
                  MemberGradeService grades) {
        this.memberMapper = memberMapper;
        this.storeMapper = storeMapper;
        this.memberTagMapper = memberTagMapper;
        this.reachLogMapper = reachLogMapper;
        this.personPort = personPort;
        this.merchantPort = merchantPort;
        this.tagService = tagService;
        this.sources = sources;
        this.totals = totals;
        this.grades = grades;
    }

    List<MemberService.Suggestion> suggest(String entityNo, String keyword) {
        boolean phone = keyword.matches("[0-9]+");
        var result = new ArrayList<MemberService.Suggestion>();
        Long after = null;
        while (true) {
            var batch = memberMapper.selectList(MemberRows.ofEntity(entityNo)
                    .gt(after != null, MbrMember::getId, after)
                    .like(!phone, MbrMember::getRemark, keyword)
                    .orderByAsc(MbrMember::getId).last("LIMIT 200"));
            if (batch.isEmpty()) {
                return result;
            }
            var people = personPort.matchPhones(batch.stream().map(MbrMember::getPersonNo).distinct().toList(),
                            phone ? keyword : null)
                    .stream().collect(Collectors.toMap(PersonPort.PersonView::personNo, p -> p));
            for (var m : batch) {
                var p = people.get(m.getPersonNo());
                if (p != null) {
                    result.add(new MemberService.Suggestion(m.getMemberNo(), m.getRemark(), m.getStatus(), p));
                    if (result.size() == 20) {
                        return result;
                    }
                }
            }
            after = batch.getLast().getId();
            if (batch.size() < 200) {
                return result;
            }
        }
    }

    PageData<MemberVO> list(String entityNo, MemberQuery q) {
        LambdaQueryWrapper<MbrMember> w = baseQuery(entityNo, q);
        // 沉睡的排最前：那是店主唯一能立刻行动的信号，埋在列表底部等于没有
        w.last("order by case when level = 'SLEEPING' then 0 else 1 end, last_order_at desc");

        long pageNo = PageBounds.page(q.page());
        // 0 = 端上没传（MemberQuery 是基本类型，JSON 缺省落成 0）
        long size = PageBounds.size(q.size() == 0 ? 20 : q.size(), 100);
        Page<MbrMember> page = memberMapper.selectPage(Page.of(pageNo, size), w);
        List<GradeThreshold> tiers = tiersFor(page.getRecords());
        List<MemberVO> rows = withTagNames(entityNo,
                page.getRecords().stream().map(m -> vo(m, q.storeNo(), tiers)).toList());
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
        Map<String, String> names = new HashMap<>();
        tagService.tags(entityNo).stream()
                .filter(t -> MbrTag.MCH.equals(t.tagType())
                        && MbrTag.ACTIVE.equals(t.status()))
                .forEach(t -> names.put(t.tagNo(), t.name()));
        Map<String, List<String>> byMember = new HashMap<>();
        memberTagMapper.selectList(Wrappers.<MbrMemberTag>lambdaQuery()
                        .eq(MbrMemberTag::getEntityNo, entityNo)
                        .in(MbrMemberTag::getMemberNo, rows.stream().map(MemberVO::memberNo).toList())
                        .orderByAsc(MbrMemberTag::getTaggedAt))
                .forEach(r -> {
                    String n = names.get(r.getTagNo());
                    if (n != null) {
                        byMember.computeIfAbsent(r.getMemberNo(), k -> new ArrayList<>()).add(n);
                    }
                });
        return rows.stream().map(v -> v.withTags(byMember.getOrDefault(v.memberNo(), List.of()))).toList();
    }

    List<MemberVOs.MyMembershipVO> myMemberships(String userNo) {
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
                            m.getLevel(), nz(m.getOrderCount()), nz(m.getTotalSpentAmount()),
                            nz(m.getReachOptOut()) == 1, nz(UtcTime.millis(m.getJoinedAt())), m.getBirthday()))
                    .toList();
        });
    }

    List<String> match(String entityNo, MemberQuery q) {
        return memberMapper.selectList(baseQuery(entityNo, q)).stream()
                .map(MbrMember::getMemberNo).toList();
    }

    List<String> matchReachable(String entityNo, MemberQuery q) {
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
                - TimeUnit.DAYS.toMillis(q.idleDays());
        LambdaQueryWrapper<MbrMember> w = MemberRows.ofEntity(entityNo)
                .eq(q.status() != null, MbrMember::getStatus, q.status())
                // 门店口径下 level 由门店行判（见下），主表这条只在按主体时生效
                .eq(q.level() != null && (q.storeNo() == null || q.storeNo().isBlank()),
                        MbrMember::getLevel, q.level())
                .eq(q.source() != null, MbrMember::getSource, q.source())
                .eq(q.gradeCode() != null, MbrMember::getGradeCode, q.gradeCode())
                .isNull(Boolean.TRUE.equals(q.ungraded()), MbrMember::getGradeCode)
                .le(idleBefore != null && !storeScoped, MbrMember::getLastOrderAt, UtcTime.of(idleBefore))
                .le(q.lastOrderBefore() != null, MbrMember::getLastOrderAt, UtcTime.of(q.lastOrderBefore()))
                .ge(q.lastOrderAfter() != null, MbrMember::getLastOrderAt, UtcTime.of(q.lastOrderAfter()))
                .ge(q.spentMin() != null, MbrMember::getTotalSpentAmount, q.spentMin())
                .le(q.spentMax() != null, MbrMember::getTotalSpentAmount, q.spentMax());

        /*
         * 按手机号找人：**必须是完整号**。
         * 前缀模糊查询会把会员库变成一本通讯录 —— 输入「138」就能翻出一屏人。
         * 完整号先经人档解析成 personNo，再按它精确匹配；号不存在时返回空页而不是报错。
         */
        if (q.phone() != null && !q.phone().isBlank()) {
            // 只查不建：查一个没来过的号码不该替他留一份人档
            String personNo = personPort.findByPhone(q.phone()).map(PersonPort.PersonView::personNo).orElse(null);
            w.eq(personNo != null, MbrMember::getPersonNo, personNo).apply(personNo == null, "1 = 0");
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
                    .stream().collect(Collectors.groupingBy(
                            MbrMemberTag::getMemberNo, Collectors.counting()))
                    .entrySet().stream()
                    .filter(e -> e.getValue() >= q.tagNos().size())
                    .map(Map.Entry::getKey).toList();
            w.in(MbrMember::getMemberNo, nos.isEmpty() ? List.of("__none__") : nos);
        }

        /*
         * 某次触达的结果（AC-17：效果页「没来的存人群 / 下单的打标签」）。
         * 按批次号取明细行 —— 这批人是那一刻发出去的名单，不随人群后来的条件变。
         */
        if (q.reachTaskNo() != null && !q.reachTaskNo().isBlank()) {
            String outcome = q.reachOutcome();
            // 「没来的」与效果页上的人数用同一段查询
            List<String> nos = MemberQuery.REACH_NOT_OPENED.equals(outcome)
                    ? reachLogMapper.absentMembers(entityNo, q.reachTaskNo())
                    : reachLogMapper.selectList(Wrappers.<MbrReachLog>lambdaQuery()
                            .eq(MbrReachLog::getEntityNo, entityNo)
                            .eq(MbrReachLog::getTaskNo, q.reachTaskNo())
                            .eq(MbrReachLog::getOutcome, MbrReachLog.SENT)
                            .isNotNull(MemberQuery.REACH_ORDERED.equals(outcome), MbrReachLog::getOrderedAt)
                            .isNotNull(MemberQuery.REACH_OPENED.equals(outcome), MbrReachLog::getOpenedAt))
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
                    .le(idleBefore != null, MbrMemberStore::getLastOrderAt, UtcTime.of(idleBefore))
                    .le(q.lastOrderBefore() != null, MbrMemberStore::getLastOrderAt, UtcTime.of(q.lastOrderBefore()))
                    .ge(q.lastOrderAfter() != null, MbrMemberStore::getLastOrderAt, UtcTime.of(q.lastOrderAfter())));
            List<String> nos = new ArrayList<>(storeRows.stream().map(MbrMemberStore::getMemberNo).toList());
            /*
             * 门店行只在这家店下过单之后才写（MemberTotals#addStoreOrder）。在本店录入、还没消费的会员（含线索）
             * 门店行上没有会员号，却是本店的人：按「首次归属门店，或在本店有档案」补进来
             * （2026-11-24 v2：柜台建了会员，名单里没有；别的门店加过、在本店再加一次的也一样）。
             * 只在没有门店行专属条件（门店等级、沉睡、下单时间）时补 —— 那些条件对没下过单的人恒不成立。
             */
            boolean storeRowOnlyFilters = q.level() != null || idleBefore != null
                    || q.lastOrderBefore() != null || q.lastOrderAfter() != null;
            if (!storeRowOnlyFilters) {
                memberMapper.selectList(MemberRows.ofStore(entityNo, q.storeNo())
                                .select(MbrMember::getMemberNo))
                        .forEach(m -> { if (!nos.contains(m.getMemberNo())) nos.add(m.getMemberNo()); });
            }
            // 一个都没有时给一个不可能命中的值，否则 in() 空集合会被 MyBatis-Plus 忽略掉，
            // 变成「整个主体的会员」—— 那正好是反的
            w.in(MbrMember::getMemberNo, nos.isEmpty() ? List.of("__none__") : nos);
        }
        return w;
    }

    Optional<MemberDetailVO> detail(String entityNo, String memberNo) {
        MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo).last("limit 1"));
        if (m == null) {
            return Optional.empty();
        }
        MbrReachLog last = reachLogMapper.selectOne(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getEntityNo, entityNo)
                .eq(MbrReachLog::getMemberNo, memberNo)
                .isNotNull(MbrReachLog::getSentAt)
                .orderByDesc(MbrReachLog::getSentAt)
                .last("limit 1"));
        return Optional.of(new MemberDetailVO(vo(m, null, tiersFor(List.of(m))), totals.stores(memberNo),
                sources.list(memberNo),
                tagService.tagsOf(entityNo, memberNo),
                last == null ? null : new MemberVOs.LastReach(last.getTaskNo(),
                        last.getScene(), nz(UtcTime.millis(last.getSentAt())),
                        UtcTime.millis(last.getOpenedAt()), UtcTime.millis(last.getOrderedAt())),
                m.getGradeCode(), m.getLevelRuleVersionNo(), m.getBirthday()));
    }

    /**
     * @param storeNo 非空时，<b>数字与分层都取这家店的</b> ——
     *                按门店经营的商家看的是「他在我这家店买过几次」，
     *                而不是「他在这个主体买过几次」。这两个数在多店主体上差得很远
     * @param tiers   当前生效的等级规则，见 {@link #tiersFor}
     */
    private MemberVO vo(MbrMember m, String storeNo, List<GradeThreshold> tiers) {
        Optional<PersonPort.PersonView> person = personPort.find(m.getPersonNo());
        String tail = person.map(PersonPort.PersonView::phoneTail).orElse(null);
        String masked = person.map(PersonPort.PersonView::phoneMasked).orElse(null);
        String level = m.getLevel();
        Integer orders = m.getOrderCount();
        Long spent = m.getTotalSpentAmount();
        Integer d90 = m.getD90OrderCount();
        Long last = UtcTime.millis(m.getLastOrderAt());
        if (storeNo != null && !storeNo.isBlank()) {
            MbrMemberStore st = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                    .eq(MbrMemberStore::getMemberNo, m.getMemberNo())
                    .eq(MbrMemberStore::getStoreNo, storeNo).last("limit 1"));
            if (st != null) {
                level = st.getLevel();
                orders = st.getOrderCount();
                spent = st.getTotalSpentAmount();
                d90 = st.getD90OrderCount();
                last = UtcTime.millis(st.getLastOrderAt());
            }
        }
        Integer days = last == null ? null : (int) ((System.currentTimeMillis() - last) / DAY);
        GradeThreshold grade = tiers.stream().filter(t -> t.code().equals(m.getGradeCode())).findFirst().orElse(null);
        return new MemberVO(m.getMemberNo(), m.getPersonNo(), tail, masked, m.getStatus(), m.getSource(),
                level, m.getFirstStoreNo(), orders, spent, d90, last, days,
                nz(m.getReachOptOut()) == 1, m.getRemark(), nz(UtcTime.millis(m.getJoinedAt())), List.of(),
                m.getGradeCode(), grade == null ? null : grade.name(),
                // 报价只给正式会员打折（MemberQueryPort#gradeDiscount），这里不能说得比它多
                grade == null || !MbrMember.ACTIVE.equals(m.getStatus()) ? null : grade.payableRateBp());
    }

    /** 这几位会员要用的等级规则，一页只查一次；都没定级就不查 */
    private List<GradeThreshold> tiersFor(List<MbrMember> members) {
        return members.stream().filter(m -> m.getGradeCode() != null).findFirst()
                .flatMap(m -> grades.active(m.getTenantNo(), m.getEntityNo())).map(GradeRuleVO::tiers).orElse(List.of());
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
