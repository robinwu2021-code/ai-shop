package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardVO;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.service.TimesCardTemplateService;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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

/** 见 {@link TimesCardTemplateService}。与券模板同一张表、同一套版本与单号做法（{@link CouponTemplateServiceImpl}）。 */
@Service
public class TimesCardTemplateServiceImpl implements TimesCardTemplateService {

    private static final String TENANT = "MAIN";
    private static final List<String> KINDS = List.of(EntTemplate.PAID_CARD);

    private record Policy(String remark) { }

    private final EntTemplateMapper templates;
    private final PmtActivityBudgetMapper quotas;
    private final PmtActivityScopeMapper scopes;
    private final EntUsageMapper usages;
    private final GoodsQueryPort goods;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final StoreOwnershipWritePort ownership;
    private final MarketingCurrency currencies;
    private final ObjectMapper json;
    private final TransactionTemplate memberTx;

    public TimesCardTemplateServiceImpl(EntTemplateMapper templates, PmtActivityBudgetMapper quotas,
            PmtActivityScopeMapper scopes, EntUsageMapper usages, GoodsQueryPort goods,
            CoreMarketingDocumentNumbers documentNumbers, StoreOwnershipWritePort ownership,
            MarketingCurrency currencies, ObjectMapper json,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx) {
        this.templates = templates;
        this.quotas = quotas;
        this.scopes = scopes;
        this.usages = usages;
        this.goods = goods;
        this.documentNumbers = documentNumbers;
        this.ownership = ownership;
        this.currencies = currencies;
        this.json = json;
        this.memberTx = new TransactionTemplate(memberTx);
    }

    @Override
    public List<TimesCardVO> list(String entityNo, boolean includeEnded) {
        return DataScopeContext.executeWithoutScope(() ->
                views(templates.latestOf(TENANT, entityNo, KINDS, null, includeEnded)));
    }

    @Override
    public TimesCardVO get(String entityNo, String cardNo) {
        return DataScopeContext.executeWithoutScope(() -> views(List.of(require(entityNo, cardNo))).getFirst());
    }

    @Override
    public TimesCardVO create(String entityNo, TimesCardSaveCmd cmd, String operatorNo) {
        SkuSnapshot sku = goods.snapshot(List.of(cmd.skuNo())).get(cmd.skuNo());
        if (sku == null || !entityNo.equals(sku.merchantNo())
                || !TimesCardSalePort.GOODS_TYPE.equals(sku.categoryType())) {
            throw BizException.of(ErrorCode.TIMES_CARD_SKU_INVALID);
        }
        String cardNo = BizKey.next(BizKey.PROMO_COUPON);
        DataScopeContext.executeWithoutScope(() -> documentNumbers.transaction(
                Map.of(DocumentType.MARKETING_COUPON_TEMPLATE, 1), () -> {
                    ownership.lockEntityAndCheck(TENANT, entityNo);
                    return memberTx.execute(tx -> {
                        EntTemplate taken = templates.cardSoldBy(TENANT, entityNo, cmd.skuNo(), now());
                        if (taken != null && !EntTemplate.DISABLED.equals(taken.getStatus())) {
                            throw BizException.of(ErrorCode.TIMES_CARD_SKU_TAKEN);
                        }
                        EntTemplate row = version(cardNo, entityNo, cmd, operatorNo);
                        row.setStatus(EntTemplate.ACTIVE);
                        row.setIssuePaused(0);
                        changed(documentNumbers.bind(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template",
                                row, cardNo, templates::insert, EntTemplate::setDocumentNo));
                        PmtActivityBudget quota = PmtActivityBudget.forTemplate(cardNo);
                        quota.setTenantNo(TENANT);
                        quota.setCurrency(row.getCurrency());
                        quota.setQuotaLimit(limit(cmd));
                        quota.setPerUserLimit(cmd.perUserLimit());
                        changed(quotas.insert(quota));
                        saveScopes(row, cmd);
                        return null;
                    });
                }));
        return get(entityNo, cardNo);
    }

    @Override
    @Transactional
    public TimesCardVO update(String entityNo, String cardNo, TimesCardSaveCmd cmd, String operatorNo) {
        DataScopeContext.executeWithoutScope(() -> {
            ownership.lockEntityAndCheck(TENANT, entityNo);
            return memberTx.execute(tx -> {
                EntTemplate current = editable(entityNo, cardNo);
                if (!current.getSaleSkuNo().equals(cmd.skuNo())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                saveLimits(cardNo, cmd);
                EntTemplate row = version(cardNo, entityNo, cmd, operatorNo);
                row.setStatus(current.getStatus());
                row.setIssuePaused(current.getIssuePaused());
                row.setCreatedAt(current.getCreatedAt());
                EntTemplate replaced = CouponTemplateServiceImpl.change(current);
                replaced.setStatus(EntTemplate.DISABLED);
                replaced.setEffectiveTo(row.getEffectiveFrom());
                changed(templates.updateById(replaced));
                changed(templates.insert(row));
                saveScopes(row, cmd);
                return null;
            });
        });
        return get(entityNo, cardNo);
    }

    @Override
    @Transactional
    public TimesCardVO setStatus(String entityNo, String cardNo, String status) {
        DataScopeContext.executeWithoutScope(() -> {
            ownership.lockEntityAndCheck(TENANT, entityNo);
            return memberTx.execute(tx -> {
                EntTemplate change = CouponTemplateServiceImpl.change(editable(entityNo, cardNo));
                if (PmtCoupon.ENDED.equals(status)) {
                    change.setStatus(EntTemplate.DISABLED);
                    change.setEffectiveTo(now());
                } else {
                    change.setIssuePaused(PmtCoupon.PAUSED.equals(status) ? 1 : 0);
                }
                changed(templates.updateById(change));
                return null;
            });
        });
        return get(entityNo, cardNo);
    }

    private EntTemplate editable(String entityNo, String cardNo) {
        EntTemplate current = require(entityNo, cardNo);
        if (EntTemplate.DISABLED.equals(current.getStatus())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return current;
    }

    private EntTemplate version(String cardNo, String entityNo, TimesCardSaveCmd c, String operatorNo) {
        LocalDateTime now = now();
        EntTemplate t = new EntTemplate();
        t.setTenantNo(TENANT);
        t.setTemplateNo(cardNo);
        t.setVersionNo(BizKey.next(BizKey.PROMO_COUPON_VERSION));
        t.setEffectiveFrom(now);
        t.setKind(EntTemplate.PAID_CARD);
        t.setEntityNo(entityNo);
        t.setSaleSkuNo(c.skuNo());
        t.setTitle(c.title());
        t.setFunder(PmtCoupon.BY_MERCHANT);
        t.setCurrency(currencies.of(entityNo));
        t.setBenefitMode(EntTemplate.SERVICE_UNITS);
        t.setBenefitValue(0L);
        t.setUsageModel("COUNT");
        t.setTotalUnits(c.units());
        t.setValidityMode(c.validityMode());
        if (PmtCoupon.RELATIVE.equals(c.validityMode())) {
            t.setValidDays(c.validDays());
        } else {
            t.setValidFrom(utc(c.startAt()));
            t.setValidUntil(utc(c.endAt()));
        }
        t.setStartBasis("PAID");
        t.setPeriodBasis("ROLLING_DAYS");
        t.setMarketZone(BusinessCalendar.current().zone().getId());
        t.setAllowedIssueModes(json.writeValueAsString(List.of(EntTemplate.PAID_ORDER)));
        t.setRedeemMode(PmtCoupon.REDEEM_STORE_CODE);
        t.setPolicySnapshot(json.writeValueAsString(new Policy(c.remark())));
        t.setReviewStatus("NONE");
        t.setPublishedBy(operatorNo);
        t.setPublishedAt(now);
        return t;
    }

    /** 改上限要先锁总量行：下单占名额也锁它，不会边改边超 */
    private void saveLimits(String cardNo, TimesCardSaveCmd c) {
        PmtActivityBudget quota = quotas.lockTemplate(TENANT, cardNo);
        if (c.totalCount() != null && c.totalCount() < quota.getQuotaUsed() + quota.getQuotaHeld()) {
            throw BizException.of(ErrorCode.COUPON_TOTAL_BELOW_ISSUED);
        }
        if (c.perUserLimit() != null && quotas.userOver(TENANT, cardNo, c.perUserLimit()) != null) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 可以改回「不限」（空），updateById 会跳过空值，所以逐列写
        changed(quotas.update(new PmtActivityBudget(), Wrappers.<PmtActivityBudget>lambdaUpdate()
                .eq(PmtActivityBudget::getId, quota.getId())
                .set(PmtActivityBudget::getQuotaLimit, limit(c))
                .set(PmtActivityBudget::getPerUserLimit, c.perUserLimit())));
    }

    private static Long limit(TimesCardSaveCmd c) {
        return c.totalCount() == null ? null : c.totalCount().longValue();
    }

    /** 门店行在前：规则快照按第一行定范围类型 */
    private void saveScopes(EntTemplate t, TimesCardSaveCmd c) {
        int sort = 0;
        for (String storeNo : c.storeNos()) {
            changed(scopes.insert(CouponTemplateServiceImpl.scopeRow(t, PmtCoupon.SCOPE_STORE, storeNo, sort++)));
        }
        for (String goodsNo : c.goodsNos()) {
            changed(scopes.insert(CouponTemplateServiceImpl.scopeRow(t, PmtCoupon.SCOPE_GOODS, goodsNo, sort++)));
        }
        if (sort == 0) {
            changed(scopes.insert(CouponTemplateServiceImpl.scopeRow(t, PmtCoupon.SCOPE_ALL, "*", 0)));
        }
    }

    private EntTemplate require(String entityNo, String cardNo) {
        List<EntTemplate> rows = templates.latestOf(TENANT, entityNo, KINDS, cardNo, true);
        if (rows.isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return rows.getFirst();
    }

    private List<TimesCardVO> views(List<EntTemplate> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> cardNos = rows.stream().map(EntTemplate::getTemplateNo).toList();
        documentNumbers.load(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template", rows,
                EntTemplate::getTemplateNo, EntTemplate::setDocumentNo);
        Map<String, PmtActivityBudget> quota = quotas.selectList(Wrappers.<PmtActivityBudget>lambdaQuery()
                        .eq(PmtActivityBudget::getTenantNo, TENANT)
                        .eq(PmtActivityBudget::getTargetType, PmtActivityBudget.TEMPLATE)
                        .eq(PmtActivityBudget::getQuotaDimension, "TOTAL")
                        .in(PmtActivityBudget::getTargetNo, cardNos)).stream()
                .collect(Collectors.toMap(PmtActivityBudget::getTargetNo, Function.identity()));
        Map<String, List<PmtActivityScope>> scope = scopes.selectList(Wrappers.<PmtActivityScope>lambdaQuery()
                        .eq(PmtActivityScope::getTenantNo, TENANT)
                        .eq(PmtActivityScope::getOwnerType, CouponTemplateServiceImpl.SCOPE_OWNER)
                        .in(PmtActivityScope::getVersionNo, rows.stream().map(EntTemplate::getVersionNo).toList())
                        .orderByAsc(PmtActivityScope::getSortNo, PmtActivityScope::getId)).stream()
                .collect(Collectors.groupingBy(PmtActivityScope::getVersionNo));
        Map<String, EntUsageMapper.Used> used = usages.byTemplate(TENANT, List.of(rows.getFirst().getEntityNo()),
                        cardNos).stream()
                .collect(Collectors.toMap(EntUsageMapper.Used::no, Function.identity()));
        Map<String, SkuSnapshot> skus = goods.snapshot(
                rows.stream().map(EntTemplate::getSaleSkuNo).distinct().toList());
        return rows.stream().map(t -> vo(t, quota.get(t.getTemplateNo()), scope.get(t.getVersionNo()),
                used.getOrDefault(t.getTemplateNo(), EntUsageMapper.Used.NONE), skus.get(t.getSaleSkuNo()))).toList();
    }

    private TimesCardVO vo(EntTemplate t, PmtActivityBudget quota, List<PmtActivityScope> scope, EntUsageMapper.Used used,
                           SkuSnapshot sku) {
        return new TimesCardVO(t.getTemplateNo(), t.getTitle(), t.getSaleSkuNo(), sku == null ? null : sku.goodsNo(),
                sku == null ? null : sku.price(), t.getCurrency(), t.getTotalUnits(), t.getValidityMode(),
                t.getValidDays(), millis(t.getValidFrom()), millis(t.getValidUntil()),
                CouponRule.refs(scope, PmtCoupon.SCOPE_STORE), CouponRule.refs(scope, PmtCoupon.SCOPE_GOODS),
                quota.getQuotaLimit() == null ? null : quota.getQuotaLimit().intValue(), quota.getPerUserLimit(),
                json.readValue(t.getPolicySnapshot(), Policy.class).remark(), t.couponStatus(), quota.getQuotaUsed(),
                quota.getQuotaHeld(), used.times(), t.getDocumentNo());
    }

    private static void changed(int rows) {
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static LocalDateTime utc(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static Long millis(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
