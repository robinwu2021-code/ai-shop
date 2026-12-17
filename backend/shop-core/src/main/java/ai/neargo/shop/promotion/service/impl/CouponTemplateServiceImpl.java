package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 商家券模板（TDD-券迁移 P1）。
 *
 * <p>模板、范围、额度都在会员营销库，写在同一个会员营销事务里；单据号登记与主体锁在主库事务里，包在外层。
 * 同一张券的改动以它的额度行为锁串行。主体由调用方按登录上下文给定、每条查询显式钉住，所以绕开数据域。
 */
@Service
public class CouponTemplateServiceImpl implements CouponTemplateService {

    private static final String TENANT = "MAIN";
    private static final String CURRENCY = "CNY";
    private static final String SCOPE_OWNER = "ENT_TEMPLATE";

    private record Policy(String scopeDesc) { }

    private final EntTemplateMapper templates;
    private final PmtActivityBudgetMapper quotas;
    private final PmtActivityScopeMapper scopes;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final StoreOwnershipWritePort ownership;
    private final ObjectMapper json;
    private final TransactionTemplate memberTx;

    public CouponTemplateServiceImpl(EntTemplateMapper templates, PmtActivityBudgetMapper quotas,
            PmtActivityScopeMapper scopes, CoreMarketingDocumentNumbers documentNumbers,
            StoreOwnershipWritePort ownership, ObjectMapper json,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx) {
        this.templates = templates;
        this.quotas = quotas;
        this.scopes = scopes;
        this.documentNumbers = documentNumbers;
        this.ownership = ownership;
        this.json = json;
        this.memberTx = new TransactionTemplate(memberTx);
    }

    @Override
    public List<CouponVO> list(String entityNo, boolean includeEnded) {
        return DataScopeContext.executeWithoutScope(() -> views(templates.latest(TENANT, entityNo, null, includeEnded)));
    }

    @Override
    public CouponVO detail(String entityNo, String couponNo) {
        return DataScopeContext.executeWithoutScope(() -> view(require(entityNo, couponNo)));
    }

    @Override
    public CouponVO save(String entityNo, CouponSaveCmd cmd, String operatorNo) {
        CouponSaveCmd rules = CouponSaveRules.normalize(cmd);
        return DataScopeContext.executeWithoutScope(() -> documentNumbers.transaction(
                Map.of(DocumentType.MARKETING_COUPON_TEMPLATE, 1), () -> {
                    ownership.lockEntityAndCheck(TENANT, entityNo);
                    return memberTx.execute(tx -> view(rules.couponNo() == null || rules.couponNo().isBlank()
                            ? create(entityNo, rules, operatorNo) : revise(entityNo, rules, operatorNo)));
                }));
    }

    @Override
    @Transactional
    public CouponVO setStatus(String entityNo, String couponNo, String status) {
        return DataScopeContext.executeWithoutScope(() -> {
            ownership.lockEntityAndCheck(TENANT, entityNo);
            return memberTx.execute(tx -> {
                lockedQuota(couponNo);
                EntTemplate current = require(entityNo, couponNo);
                // 已结束不可复活：券的有效期与预算都是按那个终点算过的
                if (EntTemplate.DISABLED.equals(current.getStatus())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                EntTemplate change = change(current);
                if (PmtCoupon.ENDED.equals(status)) {
                    change.setStatus(EntTemplate.DISABLED);
                    change.setEffectiveTo(now());
                } else {
                    change.setIssuePaused(PmtCoupon.PAUSED.equals(status) ? 1 : 0);
                }
                changed(templates.updateById(change));
                return view(require(entityNo, couponNo));
            });
        });
    }

    private EntTemplate create(String entityNo, CouponSaveCmd c, String operatorNo) {
        CouponSaveRules.check(c, 0, 0L);
        EntTemplate row = version(BizKey.next(BizKey.PROMO_COUPON), entityNo, c, operatorNo);
        row.setStatus(EntTemplate.ACTIVE);
        row.setIssuePaused(0);
        changed(documentNumbers.bind(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template", row,
                row.getTemplateNo(), templates::insert, EntTemplate::setDocumentNo));
        PmtActivityBudget quota = PmtActivityBudget.forTemplate(row.getTemplateNo());
        quota.setTenantNo(TENANT);
        quota.setCurrency(CURRENCY);
        quota.setQuotaLimit(c.totalCount() == null ? null : c.totalCount().longValue());
        quota.setBudgetLimitMinor(budget(c));
        quota.setPerUserLimit(c.perUserLimit());
        changed(quotas.insert(quota));
        saveScopes(row, c);
        return row;
    }

    /** 发布新的一版，旧版留着给已发出的券用。暂停、结束的状态随券走，不因改内容而变。 */
    private EntTemplate revise(String entityNo, CouponSaveCmd c, String operatorNo) {
        PmtActivityBudget quota = lockedQuota(c.couponNo());
        EntTemplate current = require(entityNo, c.couponNo());
        CouponSaveRules.check(c, received(quota), issuedExposure(quota));

        EntTemplate row = version(current.getTemplateNo(), entityNo, c, operatorNo);
        row.setStatus(current.getStatus());
        row.setIssuePaused(current.getIssuePaused());
        row.setEffectiveTo(current.getEffectiveTo());
        EntTemplate replaced = change(current);
        replaced.setStatus(EntTemplate.DISABLED);
        replaced.setEffectiveTo(current.getEffectiveTo() == null ? row.getEffectiveFrom() : current.getEffectiveTo());
        changed(templates.updateById(replaced));
        changed(templates.insert(row));
        // 上限可以改回「不限」（空），updateById 会跳过空值，所以逐列写；已发数只归发放那条路维护，这里不写
        changed(quotas.update(new PmtActivityBudget(), Wrappers.<PmtActivityBudget>lambdaUpdate()
                .eq(PmtActivityBudget::getId, quota.getId())
                .set(PmtActivityBudget::getQuotaLimit, c.totalCount() == null ? null : c.totalCount().longValue())
                .set(PmtActivityBudget::getBudgetLimitMinor, budget(c))
                .set(PmtActivityBudget::getPerUserLimit, c.perUserLimit())));
        saveScopes(row, c);
        return require(entityNo, row.getTemplateNo());
    }

    private EntTemplate version(String templateNo, String entityNo, CouponSaveCmd c, String operatorNo) {
        LocalDateTime now = now();
        EntTemplate t = new EntTemplate();
        t.setTenantNo(TENANT);
        t.setTemplateNo(templateNo);
        t.setVersionNo(BizKey.next(BizKey.PROMO_COUPON_VERSION));
        t.setEffectiveFrom(now);
        t.setKind(PmtCoupon.REDEEM_STORE_CODE.equals(c.redeemMode())
                ? EntTemplate.STORE_EXCHANGE : EntTemplate.ORDER_COUPON);
        t.setEntityNo(entityNo);
        t.setTitle(c.title());
        t.setFunder(PmtCoupon.BY_MERCHANT);
        t.setCurrency(CURRENCY);
        t.setBenefitMode(c.benefitMode());
        t.setBenefitValue(c.benefitValue());
        t.setBenefitCapMinor(c.benefitCapMinor());
        t.setBenefitRef(c.benefitRef());
        t.setMinAmountMinor(c.minAmountMinor());
        t.setMinQty(c.minQty());
        t.setUsageModel("COUNT");
        t.setTotalUnits(c.timesTotal());
        t.setValidityMode(c.validityMode());
        if (PmtCoupon.RELATIVE.equals(c.validityMode())) {
            t.setValidDays(c.validDays());
        } else {
            t.setValidFrom(utc(c.startAt()));
            t.setValidUntil(utc(c.endAt()));
        }
        t.setStartBasis("GRANTED");
        t.setPeriodBasis("ROLLING_DAYS");
        t.setMarketZone(BusinessCalendar.current().zone().getId());
        // 领券中心的券、活动的券商家也能定向发
        t.setAllowedIssueModes(json.writeValueAsString(PmtCoupon.ISSUE_TARGETED.equals(c.issueMode())
                ? List.of(PmtCoupon.ISSUE_TARGETED) : List.of(c.issueMode(), PmtCoupon.ISSUE_TARGETED)));
        t.setRedeemMode(c.redeemMode());
        t.setPolicySnapshot(json.writeValueAsString(new Policy(c.scopeDesc())));
        t.setReviewStatus("NONE");
        t.setPublishedBy(operatorNo);
        t.setPublishedAt(now);
        return t;
    }

    /** 没选具体对象的范围等于全店 */
    private void saveScopes(EntTemplate t, CouponSaveCmd c) {
        List<String> refs = PmtCoupon.SCOPE_ALL.equals(c.scopeType()) || c.scopeRefs() == null ? List.of()
                : c.scopeRefs().stream().filter(x -> x != null && !x.isBlank()).distinct().toList();
        if (refs.isEmpty()) {
            insertScope(t, PmtCoupon.SCOPE_ALL, "*", 0);
            return;
        }
        for (int i = 0; i < refs.size(); i++) {
            insertScope(t, c.scopeType(), refs.get(i), i);
        }
    }

    private void insertScope(EntTemplate t, String kind, String ref, int sort) {
        PmtActivityScope row = new PmtActivityScope();
        row.setTenantNo(TENANT);
        row.setOwnerType(SCOPE_OWNER);
        row.setOwnerNo(t.getTemplateNo());
        row.setVersionNo(t.getVersionNo());
        row.setScopeDimension("TARGET");
        row.setScopeKind(kind);
        row.setRefNo(ref);
        row.setIncluded(1);
        row.setSortNo(sort);
        changed(scopes.insert(row));
    }

    // ---- 读 ----

    private EntTemplate require(String entityNo, String couponNo) {
        List<EntTemplate> rows = templates.latest(TENANT, entityNo, couponNo, true);
        if (rows.isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return rows.getFirst();
    }

    private PmtActivityBudget lockedQuota(String couponNo) {
        PmtActivityBudget row = quotas.selectOne(Wrappers.<PmtActivityBudget>lambdaQuery()
                .eq(PmtActivityBudget::getTenantNo, TENANT)
                .eq(PmtActivityBudget::getTargetType, PmtActivityBudget.TEMPLATE)
                .eq(PmtActivityBudget::getTargetNo, couponNo)
                .eq(PmtActivityBudget::getQuotaDimension, "TOTAL").last("FOR UPDATE"));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private CouponVO view(EntTemplate row) {
        return views(List.of(row)).getFirst();
    }

    private List<CouponVO> views(List<EntTemplate> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        documentNumbers.load(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template", rows,
                EntTemplate::getTemplateNo, EntTemplate::setDocumentNo);
        Map<String, PmtActivityBudget> quota = quotas.selectList(Wrappers.<PmtActivityBudget>lambdaQuery()
                        .eq(PmtActivityBudget::getTenantNo, TENANT)
                        .eq(PmtActivityBudget::getTargetType, PmtActivityBudget.TEMPLATE)
                        .eq(PmtActivityBudget::getQuotaDimension, "TOTAL")
                        .in(PmtActivityBudget::getTargetNo, rows.stream().map(EntTemplate::getTemplateNo).toList()))
                .stream().collect(Collectors.toMap(PmtActivityBudget::getTargetNo, Function.identity()));
        Map<String, List<PmtActivityScope>> scope = scopes.selectList(Wrappers.<PmtActivityScope>lambdaQuery()
                        .eq(PmtActivityScope::getTenantNo, TENANT)
                        .eq(PmtActivityScope::getOwnerType, SCOPE_OWNER)
                        .in(PmtActivityScope::getVersionNo, rows.stream().map(EntTemplate::getVersionNo).toList())
                        .orderByAsc(PmtActivityScope::getSortNo, PmtActivityScope::getId))
                .stream().collect(Collectors.groupingBy(PmtActivityScope::getVersionNo));
        return rows.stream().map(t -> vo(t, quota.get(t.getTemplateNo()), scope.get(t.getVersionNo()))).toList();
    }

    /** 已用次数与已支出取自 ent_usage；下单与核销迁过来之前（TDD P3）没有写入方，恒为 0 */
    private CouponVO vo(EntTemplate t, PmtActivityBudget q, List<PmtActivityScope> scope) {
        String scopeType = scope.getFirst().getScopeKind();
        List<String> refs = PmtCoupon.SCOPE_ALL.equals(scopeType) ? List.of()
                : scope.stream().map(PmtActivityScope::getRefNo).toList();
        Integer total = q.getQuotaLimit() == null ? null : Math.toIntExact(q.getQuotaLimit());
        Long exposure = total == null ? null : CouponSaveRules.exposure(total, received(q), issuedExposure(q),
                CouponSaveRules.maxPerCoupon(t.getBenefitMode(), t.getBenefitValue(), t.getBenefitCapMinor(),
                        t.getTotalUnits()));
        return new CouponVO(t.getTemplateNo(), t.getTitle(), t.getBenefitMode(), t.getBenefitValue(),
                t.getBenefitCapMinor(), t.getBenefitRef(), t.getMinAmountMinor(), t.getMinQty(), scopeType, refs,
                json.readValue(t.getPolicySnapshot(), Policy.class).scopeDesc(), t.getValidityMode(),
                millis(t.getValidFrom()), millis(t.getValidUntil()), t.getValidDays(), issueMode(t), t.getRedeemMode(),
                t.getTotalUnits(), total, received(q), q.getPerUserLimit(), q.getBudgetLimitMinor(), exposure,
                status(t), 0, 0L, t.getDocumentNo());
    }

    private String issueMode(EntTemplate t) {
        List<String> modes = List.of(json.readValue(t.getAllowedIssueModes(), String[].class));
        return modes.contains(PmtCoupon.ISSUE_CENTER) ? PmtCoupon.ISSUE_CENTER
                : modes.contains(PmtCoupon.ISSUE_ACTIVITY) ? PmtCoupon.ISSUE_ACTIVITY : PmtCoupon.ISSUE_TARGETED;
    }

    private static String status(EntTemplate t) {
        if (EntTemplate.DISABLED.equals(t.getStatus())) return PmtCoupon.ENDED;
        return Integer.valueOf(1).equals(t.getIssuePaused()) ? PmtCoupon.PAUSED : PmtCoupon.ACTIVE;
    }

    /** 已发与占用中的都算已领：占用中的随时会变成已发 */
    private static int received(PmtActivityBudget q) {
        return Math.toIntExact(q.getQuotaUsed() + q.getQuotaHeld());
    }

    private static long issuedExposure(PmtActivityBudget q) {
        return q.getBudgetUsedMinor() + q.getBudgetHeldMinor();
    }

    /** 0 与不填都是不设预算；存 0 会变成「一分都不能发」 */
    private static Long budget(CouponSaveCmd c) {
        return c.budgetMinor() == null || c.budgetMinor() <= 0 ? null : c.budgetMinor();
    }

    /** 只写要改的列，带上读到的乐观锁版本 */
    private static EntTemplate change(EntTemplate current) {
        EntTemplate row = new EntTemplate();
        row.setId(current.getId());
        row.setVersion(current.getVersion());
        return row;
    }

    private static void changed(int rows) {
        if (rows != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static Long millis(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
