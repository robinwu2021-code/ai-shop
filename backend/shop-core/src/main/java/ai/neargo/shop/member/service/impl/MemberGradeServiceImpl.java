package ai.neargo.shop.member.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.member.config.MemberGuestCrypto;
import ai.neargo.shop.member.dto.MemberVOs.GradeRuleVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.entity.MbrLevelRule;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.member.mapper.MemberGradeMapper;
import ai.neargo.shop.member.mapper.MemberGradeMapper.Step;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberGradeService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class MemberGradeServiceImpl implements MemberGradeService {

    private static final String NO_BENEFITS = "{}";

    private final MemberGradeMapper rules;
    private final ObjectMapper json;

    public MemberGradeServiceImpl(MemberGradeMapper rules, ObjectMapper json) {
        this.rules = rules;
        this.json = json;
    }

    @Override
    public Optional<GradeRuleVO> active(String tenantNo, String entityNo) {
        return DataScopeContext.executeWithoutScope(() ->
                Optional.ofNullable(rules.active(tenantNo, entityNo, now())).map(this::view));
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public GradeRuleVO publish(String tenantNo, String entityNo, Basis basis, List<GradeThreshold> tiers,
                               String expectedVersionNo, String operatorNo) {
        requireAscending(basis, tiers);
        return DataScopeContext.executeWithoutScope(() -> {
            try {
                MbrLevelRule before = close(tenantNo, entityNo, expectedVersionNo, false);
                MbrLevelRule rule = insert(tenantNo, entityNo, basis, tiers, operatorNo,
                        before == null ? now() : before.getEffectiveTo());
                apply(rule, null);
                return view(rule);
            } catch (DuplicateKeyException | ConcurrencyFailureException raced) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        });
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void stop(String tenantNo, String entityNo, String expectedVersionNo) {
        DataScopeContext.executeWithoutScope(() -> {
            if (close(tenantNo, entityNo, expectedVersionNo, true) == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            return rules.clear(tenantNo, entityNo);
        });
    }

    @Override
    public void regrade(String tenantNo, String entityNo, String memberNo) {
        DataScopeContext.executeWithoutScope(() -> {
            MbrLevelRule rule = rules.active(tenantNo, entityNo, now());
            return rule == null ? 0 : apply(rule, memberNo);
        });
    }

    /** 锁住当前版本，核对是不是操作人看到的那一版，然后结束它。没有当前版本返回 null */
    private MbrLevelRule close(String tenantNo, String entityNo, String expectedVersionNo, boolean disable) {
        LocalDateTime now = now();
        MbrLevelRule current = rules.lockCurrent(tenantNo, entityNo, now);
        if (!Objects.equals(current == null ? null : current.getVersionNo(), expectedVersionNo)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (current == null) {
            return null;
        }
        // 结束时刻必须晚于开始时刻，同一毫秒里连着发布两次也一样
        LocalDateTime earliest = current.getEffectiveFrom().plus(1, ChronoUnit.MILLIS);
        current.setEffectiveTo(now.isBefore(earliest) ? earliest : now);
        if (disable) {
            current.setStatus(MbrLevelRule.DISABLED);
        }
        rules.updateById(current);
        return current;
    }

    private MbrLevelRule insert(String tenantNo, String entityNo, Basis basis, List<GradeThreshold> tiers,
                                String operatorNo, LocalDateTime from) {
        // 规则号由主体推出、版本号带序号：两个人同时第一次发布时没有行可锁，靠唯一键挡住后到的
        String ruleNo = "GR" + MemberGuestCrypto.hash(tenantNo, entityNo).substring(0, 20);
        long seq = rules.selectCount(Wrappers.<MbrLevelRule>lambdaQuery()
                .eq(MbrLevelRule::getTenantNo, tenantNo).eq(MbrLevelRule::getRuleNo, ruleNo)) + 1;
        MbrLevelRule rule = new MbrLevelRule();
        rule.setTenantNo(tenantNo);
        rule.setRuleNo(ruleNo);
        rule.setVersionNo(ruleNo + "-" + seq);
        rule.setEntityNo(entityNo);
        rule.setScopeType(MemberRows.ENTITY);
        rule.setScopeNo(entityNo);
        rule.setStatus(MbrLevelRule.ACTIVE);
        rule.setEffectiveFrom(from);
        rule.setBasis(basis.name());
        rule.setLevelsJson(json.writeValueAsString(tiers));
        rule.setBenefitsJson(NO_BENEFITS);
        rule.setDowngradePolicy(MbrLevelRule.DOWNGRADE_PERIODIC);
        rule.setPublishedBy(operatorNo);
        rule.setPublishedAt(from);
        rules.insert(rule);
        return rule;
    }

    private int apply(MbrLevelRule rule, String memberNo) {
        Basis basis = Basis.valueOf(rule.getBasis());
        List<Step> highestFirst = tiers(rule).reversed().stream()
                .map(t -> new Step(t.code(), minOf(basis, t))).toList();
        return rules.regrade(rule.getTenantNo(), rule.getEntityNo(), memberNo, rule.getVersionNo(),
                basis == Basis.SPEND, highestFirst);
    }

    /** 跨级的约束：编码不重复，门槛从低到高，而且填的是这种定级方式要的那一个 */
    private static void requireAscending(Basis basis, List<GradeThreshold> tiers) {
        var codes = new HashSet<String>();
        long previous = -1;
        for (GradeThreshold tier : tiers) {
            Long min = minOf(basis, tier);
            if (min == null || min <= previous || !codes.add(tier.code())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            previous = min;
        }
    }

    private static Long minOf(Basis basis, GradeThreshold tier) {
        if (basis == Basis.SPEND) {
            return tier.minSpentMinor();
        }
        return tier.minOrders() == null ? null : tier.minOrders().longValue();
    }

    private List<GradeThreshold> tiers(MbrLevelRule rule) {
        return json.readValue(rule.getLevelsJson(), new TypeReference<>() { });
    }

    private GradeRuleVO view(MbrLevelRule rule) {
        return new GradeRuleVO(rule.getVersionNo(), Basis.valueOf(rule.getBasis()), tiers(rule),
                rule.getEffectiveFrom().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}
