package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberScopeService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.spi.user.PersonPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 会员档案：建档、录入、认领、改备注与状态、退订，以及顺带补的品牌或门店范围那一行。事务由 {@code MemberServiceImpl} 起。 */
@Component
class MemberProfiles {

    private static final Logger log = LoggerFactory.getLogger(MemberProfiles.class);

    /** 目前只有一个租户，付款、退款事件里不带它 */
    private static final String TENANT = "MAIN";

    private final MemberMapper memberMapper;
    private final PersonPort personPort;
    private final MemberScopeService scopeMembers;
    private final MemberTagService tagService;
    private final MemberGradeService grades;
    private final MemberSources sources;

    MemberProfiles(MemberMapper memberMapper,
                   PersonPort personPort,
                   MemberScopeService scopeMembers,
                   MemberTagService tagService,
                   MemberGradeService grades,
                   MemberSources sources) {
        this.memberMapper = memberMapper;
        this.personPort = personPort;
        this.scopeMembers = scopeMembers;
        this.tagService = tagService;
        this.grades = grades;
        this.sources = sources;
    }

    Optional<MbrMember> find(String entityNo, String personNo) {
        return Optional.ofNullable(memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                .eq(MbrMember::getPersonNo, personNo).last("limit 1")));
    }

    MbrMember create(String entityNo, String personNo, String source, String storeNo, long now) {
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
        m.setTotalSpentAmount(0L);
        m.setD90OrderCount(0);
        m.setD90SpentAmount(0L);
        m.setLevel(MbrMember.LEVEL_NEW);
        m.setReachOptOut(0);
        m.setJoinedAt(UtcTime.of(now));
        try {
            memberMapper.insert(m);
        } catch (DuplicateKeyException e) {
            // 并发：同一个人的两单同时回调。回读那一条，不报错；带锁读才看得到别的事务刚提交的行
            MbrMember other = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                    .eq(MbrMember::getPersonNo, personNo).last("LIMIT 1 FOR UPDATE"));
            if (other == null) {
                throw e;
            }
            return other;
        }
        grades.regrade(TENANT, entityNo, m.getMemberNo());
        return m;
    }

    MbrMember join(String entityNo, String personNo, String storeNo) {
        if (personNo == null || personNo.isBlank()) {
            // 端上据此弹一次手机号授权 —— 这不是报错，是引导
            throw BizException.of(ErrorCode.MEMBER_PHONE_REQUIRED);
        }
        Optional<MbrMember> exist = find(entityNo, personNo);
        if (exist.isPresent()) {
            syncScope(exist.get(), storeNo, "SYSTEM", null);
            return exist.get();     // 重复点「加入」是常态，不该报错
        }
        long now = System.currentTimeMillis();
        MbrMember m = create(entityNo, personNo, MbrMember.SOURCE_SEARCH, storeNo, now);
        sources.record(m, MbrMember.SOURCE_SEARCH, storeNo, true, now, null, null);
        syncScope(m, storeNo, "SYSTEM", null);
        return m;
    }

    MbrMember enroll(String entityNo, String phone, String remark, List<String> tagNos,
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
            sources.record(m, MbrMember.SOURCE_MANUAL, storeNo, true, now, operatorNo, null);
        }
        // 已存在就把备注并进去，不报错 —— 店员重复录入是常态
        if (remark != null && !remark.isBlank()) {
            m.setRemark(remark.trim());
        }
        memberMapper.updateById(m);
        if (tagNos != null && !tagNos.isEmpty()) {
            tagService.tag(entityNo, List.of(m.getMemberNo()), tagNos, List.of(), operatorNo);
        }
        syncScope(m, storeNo, operatorNo, remark);
        return m;
    }

    /** 各范围的线索一起转正；返回值只数主体行。 */
    int claimByPerson(String personNo) {
        List<MbrMember> leads = memberMapper.selectList(MemberRows.everyScope()
                .eq(MbrMember::getPersonNo, personNo)
                .eq(MbrMember::getStatus, MbrMember.LEAD));
        long now = System.currentTimeMillis();
        for (MbrMember m : leads) {
            m.setStatus(MbrMember.ACTIVE);
            m.setClaimedAt(UtcTime.of(now));
            memberMapper.updateById(m);
        }
        int entities = (int) leads.stream().filter(m -> MemberRows.ENTITY.equals(m.getScopeType())).count();
        if (!leads.isEmpty()) {
            log.info("[member] 人档 {} 绑定账号，{} 条线索会员转正，其中主体 {} 条", personNo, leads.size(), entities);
        }
        return entities;
    }

    MbrMember patch(String entityNo, String memberNo, String remark, String status) {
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
        memberMapper.update(null, MemberRows.updateOfEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo)
                // 显式 set：updateById 默认跳过 null，清空备注那一下会静默失败
                .set(MbrMember::getRemark, m.getRemark())
                .set(MbrMember::getStatus, m.getStatus())
                // 条件更新不走审计填充：不显式写，updated_at 不动，收银机增量快照就漏掉这次改动
                .set(MbrMember::getUpdatedAt, LocalDateTime.now()));
        return m;
    }

    private MbrMember ofUser(String userNo, String entityNo) {
        return personPort.findByUser(userNo).flatMap(person -> find(entityNo, person.personNo()))
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    void setBirthdayByUser(String userNo, String entityNo, String birthday) {
        setBirthday(entityNo, ofUser(userNo, entityNo).getMemberNo(), birthday);
    }

    void setBirthday(String entityNo, String memberNo, String birthday) {
        // 显式 set：清空是写 null
        int rows = memberMapper.update(null, MemberRows.updateOfEntity(entityNo)
                .eq(MbrMember::getMemberNo, memberNo)
                .set(MbrMember::getBirthday, birthday == null || birthday.isBlank() ? null : birthday)
                .set(MbrMember::getUpdatedAt, LocalDateTime.now()));
        if (rows == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    /** 他自己关或开这家店的消息，按账号反查，不收端上传来的会员号 */
    void setReachOptOutByUser(String userNo, String entityNo, boolean optOut) {
        /*
         * 会员号可猜，收下就等于「谁都能替别人退订」——
         * 而退订这件事一旦能被别人代劳，它就不再是承诺。
         */
        MbrMember m = ofUser(userNo, entityNo);
        memberMapper.update(null, MemberRows.updateOfEntity(entityNo)
                .eq(MbrMember::getId, m.getId())
                .set(MbrMember::getReachOptOut, optOut ? 1 : 0));
        log.info("[member] 用户 {} 把 {} 的消息开关改为 {}", userNo, entityNo,
                optOut ? "关" : "开");
    }

    void setReachOptOut(String entityNo, String memberNo, boolean optOut) {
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
        memberMapper.update(null, MemberRows.updateOfEntity(entityNo)
                .eq(MbrMember::getId, m.getId())
                .set(MbrMember::getReachOptOut, optOut ? 1 : 0));
        log.info("[member] {} 的消息开关改为 {}", memberNo, optOut ? "关" : "开");
    }

    /** 入会顺带补当前门店所属品牌或独立门店的那一行。门店、人档认不出来时只留主体行，不让入会失败。 */
    void syncScope(MbrMember m, String store, String actor, String privateRemark) {
        if (store == null || store.isBlank()) {
            return;
        }
        // 插入没带租户、靠库默认值的，读回来再用，不猜
        if (m.getTenantNo() == null) {
            var persisted = memberMapper.selectById(m.getId());
            if (persisted == null || persisted.getTenantNo() == null) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            m.setTenantNo(persisted.getTenantNo());
        }
        // 先判再进写事务：里层事务失败会把外层标成只能回滚，接住异常也没用
        try {
            scopeMembers.scope(m.getTenantNo(), m.getEntityNo(), store);
            scopeMembers.identity(m.getTenantNo(), m.getPersonNo());
        } catch (BizException e) {
            if (e.errorCode() == ErrorCode.NOT_FOUND) {
                log.debug("[member-scope] 门店或人档认不出，只留主体行");
                return;
            }
            throw e;
        }
        scopeMembers.enroll(m.getTenantNo(), m.getEntityNo(), store, m.getPersonNo(),
                actor == null ? "SYSTEM" : actor, privateRemark);
    }
}
