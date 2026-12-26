package ai.neargo.shop.member.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberSegmentService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.PersonPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 人群 → 可触达账号（{@link MemberQueryPort}）。
 *
 * <p><b>两个数分开算</b>：命中多少人是条件的事，能发给多少人还要看
 * 他有没有账号、退没退订。发放页要能说出「25 发出、12 跳过」，
 * 而那 12 个里有多少是「还没注册」必须由这里报出来 —— 营销域看不见会员的身份字段。
 */
@Component
public class MemberQueryPortImpl implements MemberQueryPort, PosSaleMemberPort {
    @Override public String userOf(String tenant, String entity, String store, String memberNo) {
        String person = checkoutPerson(tenant, entity, store, memberNo);
        if (person == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String user = personPort.find(person)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND)).userNo();
        return user == null || user.isBlank() ? null : user;
    }

    @Override public String requirePerson(String tenant, String entity, String store, String memberNo) {
        String person = personOf(tenant, entity, store, memberNo);
        if (person == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return person;
    }

    @Override public boolean active(String tenant,String entity,String store,String memberNo) {
        return memberNo != null && checkoutPerson(tenant, entity, store, memberNo) != null;
    }

    /** 绕开数据域的理由同 {@link #personOf} */
    private String checkoutPerson(String tenant, String entity, String store, String memberNo) {
        return DataScopeContext.executeWithoutScope(() ->
                memberMapper.checkoutPerson(tenant, entity, store, memberNo));
    }

    /** 租户、主体、门店都在条件里；店员登录时按数据范围再收一次会收成查不到人 */
    private String personOf(String tenant, String entity, String store, String memberNo) {
        return DataScopeContext.executeWithoutScope(() ->
                memberMapper.posMemberPerson(tenant, entity, store, memberNo));
    }


    private final MemberSegmentService segmentService;
    /** 受众判断要标签集合。同域直接依赖，不必绕 Port */
    private final ai.neargo.shop.member.service.MemberTagService tagService;
    private final MemberMapper memberMapper;
    private final PersonPort personPort;

    public MemberQueryPortImpl(MemberSegmentService segmentService, MemberMapper memberMapper,
                               PersonPort personPort,
                               ai.neargo.shop.member.service.MemberTagService tagService) {
        this.tagService = tagService;
        this.segmentService = segmentService;
        this.memberMapper = memberMapper;
        this.personPort = personPort;
    }

    @Override
    public List<DueMember> due(DueQuery q) {
        return memberMapper.selectList(MemberRows.ofEntity(q.entityNo()).eq(MbrMember::getStatus, MbrMember.ACTIVE)
                        .gt(MbrMember::getId, q.afterId())
                        .in(!q.birthdays().isEmpty(), MbrMember::getBirthday, q.birthdays())
                        .ge(q.lastOrderFrom() != null, MbrMember::getLastOrderAt, UtcTime.of(q.lastOrderFrom()))
                        .le(q.lastOrderTo() != null, MbrMember::getLastOrderAt, UtcTime.of(q.lastOrderTo()))
                        .orderByAsc(MbrMember::getId).last("LIMIT " + q.limit())).stream()
                .map(m -> new DueMember(m.getId(),
                        personPort.find(m.getPersonNo()).map(PersonPort.PersonView::userNo).orElse(null),
                        m.getBirthday(), UtcTime.millis(m.getLastOrderAt()))).toList();
    }

    @Override
    public Map<String, MemberBrief> membersAmong(String entityNo, java.util.Set<String> userNos) {
        // 绕开数据域的理由同 judge
        return DataScopeContext.executeWithoutScope(() -> {
            var byPerson = personPort.findByUsers(userNos).stream()
                    .collect(java.util.stream.Collectors.toMap(PersonPort.PersonView::personNo,
                            PersonPort.PersonView::userNo));
            if (byPerson.isEmpty()) {
                return Map.<String, MemberBrief>of();
            }
            return memberMapper.selectList(MemberRows.ofEntity(entityNo).eq(MbrMember::getStatus, MbrMember.ACTIVE)
                            .in(MbrMember::getPersonNo, byPerson.keySet())).stream()
                    .collect(java.util.stream.Collectors.toMap(row -> byPerson.get(row.getPersonNo()),
                            row -> new MemberBrief(row.getRemark())));
        });
    }

    @Override
    public MemberSnapshot judge(String entityNo, String userNo) {
        if (entityNo == null || userNo == null || userNo.isBlank()) {
            return MemberSnapshot.notMember();
        }
        /*
         * 绕开数据域：这一刻的会话是**买家自己**（SELF），而 mbr_* 按 entity_no 登记。
         * 不绕的话查出来恒为空 —— 表现是「所有人都不是会员」，
         * 于是会员专享活动对谁都不生效，而日志干净、接口成功。
         */
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> {
            String personNo = personPort.findByUser(userNo)
                    .map(PersonPort.PersonView::personNo).orElse(null);
            if (personNo == null) {
                return MemberSnapshot.notMember();
            }
            MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                    .eq(MbrMember::getPersonNo, personNo).last("limit 1"));
            if (m == null || !MbrMember.ACTIVE.equals(m.getStatus())) {
                // 线索会员不算会员：商家录了个号不等于这个人来过
                return MemberSnapshot.notMember();
            }
            java.util.Set<String> tags = tagService.tagsOf(entityNo, m.getMemberNo()).stream()
                    .map(ai.neargo.shop.member.dto.MemberVOs.TagVO::tagNo)
                    .collect(java.util.stream.Collectors.toSet());
            java.util.Set<String> segments = new java.util.HashSet<>();
            for (var sg : segmentService.list(entityNo)) {
                if (segmentService.matches(entityNo, sg.segmentNo(), m.getMemberNo())) {
                    segments.add(sg.segmentNo());
                }
            }
            return new MemberSnapshot(true, m.getLevel(), m.getSource(), tags, segments);
        });
    }

    @Override
    public Optional<GradeDiscount> gradeDiscount(String tenantNo, String entityNo, String userNo) {
        // 绕开数据域的理由同 judge
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                personPort.findByUser(userNo).map(PersonPort.PersonView::personNo)
                        .map(person -> memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                                .eq(MbrMember::getPersonNo, person).eq(MbrMember::getStatus, MbrMember.ACTIVE).last("limit 1")))
                        .flatMap(m -> gradeService.discount(tenantNo, entityNo, m.getGradeCode())));
    }

    @Override
    public Optional<GradeDiscount> memberGradeDiscount(String tenantNo, String entityNo, String memberNo) {
        // 绕开数据域的理由同 judge
        return DataScopeContext.executeWithoutScope(() ->
                Optional.ofNullable(memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                                .eq(MbrMember::getMemberNo, memberNo)
                                .in(MbrMember::getStatus, MbrMember.ACTIVE, MbrMember.LEAD)))
                        .flatMap(m -> gradeService.discount(tenantNo, entityNo, m.getGradeCode())));
    }

    /** 会员价按权益等级打折要用 */
    private MemberGradeService gradeService;

    @Autowired
    public void setGradeService(MemberGradeService gradeService) {
        this.gradeService = gradeService;
    }

    /** 按分层筛人要用；setter 注入，免得改构造函数（切片测试里没有它时预设人群不可用） */
    private ai.neargo.shop.member.service.MemberService memberService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMemberService(ai.neargo.shop.member.service.MemberService memberService) {
        this.memberService = memberService;
    }

    /**
     * 预设人群的键：{@code @ALL} / {@code @NEW} / {@code @REGULAR} / {@code @LOYAL} / {@code @SLEEPING}。
     * 以 @ 开头是为了与存下来的人群号（{@code SG…}）永不相撞。不是预设时返回 null。
     */
    static String presetLevel(String segmentNo) {
        if (segmentNo == null || !segmentNo.startsWith("@")) {
            return null;
        }
        String level = segmentNo.substring(1);
        return java.util.Set.of(PRESET_ALL, "NEW", "REGULAR", "LOYAL", "SLEEPING").contains(level) ? level : null;
    }

    private static final String PRESET_ALL = "ALL";

    @Override
    public SegmentAudience resolveSegment(String entityNo, String segmentNo, String scene) {
        /*
         * 预设人群（@ALL / @NEW / @LOYAL …，原型 s18 的前四行）按分层现筛，不要求商家先存一个人群 ——
         * 「发给沉睡会员」是最常见的一次发放。与存下来的人群、与新的多项受众走同一个解析器。
         */
        AudienceResolution r = resolve(entityNo, itemsOf(segmentNo), scene);
        return new SegmentAudience(r.matched(), r.reachable());
    }

    /** 旧的「一个人群号 / 预设键」 → 受众项 */
    static List<AudienceItem> itemsOf(String segmentNo) {
        String level = presetLevel(segmentNo);
        if (level == null) {
            return List.of(new AudienceItem(AudienceItem.SEGMENT, segmentNo));
        }
        return List.of(PRESET_ALL.equals(level)
                ? new AudienceItem(AudienceItem.ALL, "*")
                : new AudienceItem(AudienceItem.LEVEL, level));
    }

    @Override
    public AudienceResolution resolve(String entityNo, List<AudienceItem> items, String scene) {
        /*
         * 绕开数据域：调用方是发券 / 活动（商家会话，维度 SELF = 商家账号号），而 mbr_* 按 entity_no 登记 ——
         * 不绕的话拼 1=0，「发给沉睡会员」算出 0 人、活动覆盖人数恒为 0，且不报错。
         * entityNo 由调用方显式给出，每条查询都按它过滤。
         */
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                resolver.resolve(entityNo, items, scene));
    }

    @Override
    public boolean matchesRule(String entityNo, String userNo, String ruleSnapshot) {
        if (entityNo == null || userNo == null || userNo.isBlank() || ruleSnapshot == null) {
            return false;
        }
        // 与 judge 同一个理由绕开数据域：这一刻的会话是买家自己，mbr_* 按 entity_no 登记
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> {
            String personNo = personPort.findByUser(userNo)
                    .map(PersonPort.PersonView::personNo).orElse(null);
            if (personNo == null) {
                return false;
            }
            MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                    .eq(MbrMember::getPersonNo, personNo).last("limit 1"));
            return m != null && MbrMember.ACTIVE.equals(m.getStatus())
                    && segmentService.matchesSnapshot(entityNo, ruleSnapshot, m.getMemberNo());
        });
    }

    @Override
    public String segmentSnapshot(String entityNo, String segmentNo) {
        // 同 resolve：活动保存在商家会话里，读人群条件要绕开数据域，否则快照恒为空
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                segmentService.snapshot(entityNo, segmentNo));
    }

    /** 受众解析（发消息、发券、活动共用）。setter 注入，理由同 memberService */
    private ai.neargo.shop.member.service.impl.AudienceResolver resolver;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResolver(ai.neargo.shop.member.service.impl.AudienceResolver resolver) {
        this.resolver = resolver;
    }
}
