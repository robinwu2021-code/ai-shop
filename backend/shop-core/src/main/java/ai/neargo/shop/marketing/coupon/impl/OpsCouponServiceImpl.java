package ai.neargo.shop.marketing.coupon.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.marketing.coupon.OpsCouponService;
import ai.neargo.shop.marketing.coupon.dto.CouponIssueVO;
import ai.neargo.shop.marketing.coupon.dto.CouponSaveCmd;
import ai.neargo.shop.marketing.coupon.dto.CouponVO;
import ai.neargo.shop.marketing.coupon.dto.OpsCouponVO;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs;
import ai.neargo.shop.promotion.entity.EntIssueBatch;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntIssueBatchMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponGrantService.DirectTarget;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 运营端的券（TDD-券迁移 P4）：规则与写入用 {@link CouponTemplateService}、{@link CouponGrantService}，这里只管范围与老契约形状。 */
@Service
public class OpsCouponServiceImpl implements OpsCouponService {

    private static final String TENANT = "MAIN";
    private static final String FULL_CUT = "FULL_CUT";
    private static final String DISCOUNT = "DISCOUNT";
    private static final Set<String> STATUSES = Set.of(PmtCoupon.ACTIVE, PmtCoupon.PAUSED, PmtCoupon.ENDED);

    private final CouponTemplateService coupons;
    private final CouponGrantService grants;
    private final EntTemplateMapper templates;
    private final PmtActivityBudgetMapper quotas;
    private final EntIssueBatchMapper batches;
    private final EntUsageMapper usages;
    private final UserQueryPort users;
    private final MerchantQueryPort merchants;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final ObjectMapper json;

    public OpsCouponServiceImpl(CouponTemplateService coupons, CouponGrantService grants, EntTemplateMapper templates,
            PmtActivityBudgetMapper quotas, EntIssueBatchMapper batches, EntUsageMapper usages, UserQueryPort users,
            MerchantQueryPort merchants, CoreMarketingDocumentNumbers documentNumbers, ObjectMapper json) {
        this.coupons = coupons;
        this.grants = grants;
        this.templates = templates;
        this.quotas = quotas;
        this.batches = batches;
        this.usages = usages;
        this.users = users;
        this.merchants = merchants;
        this.documentNumbers = documentNumbers;
        this.json = json;
    }

    @Override
    public List<OpsCouponVO> list(String status, boolean showArchived) {
        // 不绕开数据域：配了商家域的运营该只看到自己那几家的券
        List<EntTemplate> rows = templates.selectList(governed()
                .isNull(!showArchived, EntTemplate::getArchivedAt)
                .orderByDesc(EntTemplate::getCreatedAt, EntTemplate::getId));
        return views(rows.stream().filter(t -> status == null || status.isBlank()
                || status.equals(t.couponStatus())).toList());
    }

    @Override
    public OpsCouponVO save(CouponSaveCmd c, String operatorNo) {
        if (c.totalCount() == null || c.startAt() == null || c.endAt() == null
                || !FULL_CUT.equals(c.type()) && !DISCOUNT.equals(c.type())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 不限量的券算不出敞口
        if (c.totalCount() <= 0) {
            throw BizException.of(ErrorCode.COUPON_TOTAL_COUNT_REQUIRED);
        }
        boolean discount = DISCOUNT.equals(c.type());
        String couponNo = coupons.save(PmtActivity.PLATFORM_ENTITY, new CouponVOs.CouponSaveCmd(c.couponNo(), c.title(),
                discount ? PmtCoupon.PERCENT : PmtCoupon.CASH,
                discount ? c.discountRate() == null ? null : Long.valueOf(c.discountRate()) : c.faceMinor(),
                discount ? c.maxDiscountMinor() : null, null, c.thresholdMinor(), null, PmtCoupon.SCOPE_ALL, List.of(), null,
                PmtCoupon.ABSOLUTE, c.startAt(), c.endAt(), null, PmtCoupon.ISSUE_CENTER, PmtCoupon.REDEEM_ORDER, 1,
                c.totalCount(), c.perUserLimit(), c.budgetMinor()), operatorNo).couponNo();
        return view(couponNo);
    }

    @Override
    public OpsCouponVO setBudget(String couponNo, long budgetMinor) {
        coupons.setBudget(require(couponNo).getEntityNo(), couponNo, budgetMinor);
        return view(couponNo);
    }

    @Override
    public CouponVO setStatus(String couponNo, String status, String reason) {
        if (reason == null || reason.isBlank() || !STATUSES.contains(status)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        EntTemplate t = require(couponNo);
        if (EntTemplate.DISABLED.equals(t.getStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        coupons.setStatus(t.getEntityNo(), couponNo, status);
        OpsCouponVO v = view(couponNo);
        boolean platform = PmtActivity.PLATFORM_ENTITY.equals(t.getEntityNo());
        return new CouponVO(v.couponNo(), v.name(), v.type(), FULL_CUT.equals(v.type()) ? v.value() : 0L,
                DISCOUNT.equals(v.type()) ? (int) v.value() : 0, v.threshold(), v.maxDiscountMinor(), v.funder(),
                v.merchantNo(), v.validFrom(), v.validTo(), Math.max(0, v.totalCount() - v.issued()), false, v.status(),
                platform ? "全平台可用" : "仅限" + merchants.find(t.getEntityNo())
                        .map(MerchantQueryPort.MerchantBrief::merchantName).orElse(t.getEntityNo()), v.documentNo());
    }

    @Override
    public long setArchived(String couponNo, boolean archived) {
        coupons.setArchived(require(couponNo).getEntityNo(), couponNo, archived);
        return archived ? view(couponNo).archivedAt() : 0L;
    }

    @Override
    public CouponIssueVO issue(String couponNo, String target, String targetDesc, String userNo, int count, String operatorNo) {
        if (count <= 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        require(couponNo);
        // 「定向说明」是自由文本，社区、新客、全体都给不出收件人；按名字猜，猜错就是把钱发给了别人
        if (!EntIssueBatch.SINGLE_USER.equals(target)) {
            throw BizException.of(ErrorCode.NOT_IMPLEMENTED);
        }
        if (userNo == null || userNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (users.find(userNo).isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String batchNo = grants.issueTo(couponNo, userNo, count, new DirectTarget(target, targetDesc), operatorNo);
        return DataScopeContext.executeWithoutScope(() -> issueViews(batches.selectList(issued()
                .eq(EntIssueBatch::getBatchNo, batchNo)))).getFirst();
    }

    @Override
    public List<CouponIssueVO> issues(String couponNo) {
        boolean one = couponNo != null && !couponNo.isBlank();
        // 带着数据域查：别家的券与不存在的券一样回「没有」
        List<String> versions = !one ? List.of() : templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                        .select(EntTemplate::getVersionNo).eq(EntTemplate::getTenantNo, TENANT)
                        .eq(EntTemplate::getTemplateNo, couponNo))
                .stream().map(EntTemplate::getVersionNo).toList();
        if (one && versions.isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        // 批次上有主体号，数据域直接裁在它上面
        return issueViews(batches.selectList(issued().in(one, EntIssueBatch::getTemplateVersionNo, versions)
                .orderByDesc(EntIssueBatch::getId)));
    }

    private static LambdaQueryWrapper<EntIssueBatch> issued() {
        return Wrappers.<EntIssueBatch>lambdaQuery().eq(EntIssueBatch::getTenantNo, TENANT)
                .eq(EntIssueBatch::getIssueMode, EntIssueBatch.SINGLE_USER);
    }

    private List<CouponIssueVO> issueViews(List<EntIssueBatch> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            documentNumbers.load(DocumentType.MARKETING_COUPON_ISSUE, "PMT", "ent_issue_batch", rows,
                    EntIssueBatch::getBatchNo, EntIssueBatch::setDocumentNo);
            // 券名取发放那一版的：之后改名，这条记录仍读得懂
            Map<String, EntTemplate> version = templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                            .eq(EntTemplate::getTenantNo, TENANT).in(EntTemplate::getVersionNo,
                                    rows.stream().map(EntIssueBatch::getTemplateVersionNo).distinct().toList()))
                    .stream().collect(Collectors.toMap(EntTemplate::getVersionNo, Function.identity()));
            return rows.stream().map(b -> {
                EntTemplate t = version.get(b.getTemplateVersionNo());
                DirectTarget target = json.readValue(b.getAudienceSnapshot(), DirectTarget.class);
                return new CouponIssueVO(b.getBatchNo(), t.getTemplateNo(), t.getTitle(), target.target(),
                        target.targetDesc(), b.getIssuedCount(), amount(t, b.getMaxExposureMinor()), b.getOperatorNo(),
                        b.getIssuedAt().toInstant(ZoneOffset.UTC).toEpochMilli(), b.getDocumentNo());
            }).toList();
        });
    }

    /** 这一页管的券，各取最新一版。查询时带着当前的数据域 */
    private static LambdaQueryWrapper<EntTemplate> governed() {
        return Wrappers.<EntTemplate>lambdaQuery().eq(EntTemplate::getTenantNo, TENANT)
                .and(w -> w.eq(EntTemplate::getEntityNo, PmtActivity.PLATFORM_ENTITY)
                        .or().likeRight(EntTemplate::getTemplateNo, CouponTemplateService.CAMPAIGN_PREFIX))
                .inSql(EntTemplate::getId, EntTemplateMapper.LATEST_IDS);
    }

    private EntTemplate require(String couponNo) {
        EntTemplate t = DataScopeContext.executeWithoutScope(() ->
                templates.selectOne(governed().eq(EntTemplate::getTemplateNo, couponNo)));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return t;
    }

    private OpsCouponVO view(String couponNo) {
        return views(List.of(require(couponNo))).getFirst();
    }

    private List<OpsCouponVO> views(List<EntTemplate> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> nos = rows.stream().map(EntTemplate::getTemplateNo).toList();
        return DataScopeContext.executeWithoutScope(() -> {
            documentNumbers.load(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template", rows,
                    EntTemplate::getTemplateNo, EntTemplate::setDocumentNo);
            Map<String, PmtActivityBudget> quota = quotas.selectList(Wrappers.<PmtActivityBudget>lambdaQuery()
                            .eq(PmtActivityBudget::getTenantNo, TENANT)
                            .eq(PmtActivityBudget::getTargetType, PmtActivityBudget.TEMPLATE)
                            .eq(PmtActivityBudget::getQuotaDimension, "TOTAL")
                            .in(PmtActivityBudget::getTargetNo, nos))
                    .stream().collect(Collectors.toMap(PmtActivityBudget::getTargetNo, Function.identity()));
            Map<String, Integer> used = usages.byTemplate(TENANT, rows.stream().map(EntTemplate::getEntityNo).distinct().toList(), nos)
                    .stream().collect(Collectors.toMap(EntUsageMapper.Used::no, EntUsageMapper.Used::times));
            return rows.stream().map(t -> vo(t, quota.get(t.getTemplateNo()), used.getOrDefault(t.getTemplateNo(), 0))).toList();
        });
    }

    private static OpsCouponVO vo(EntTemplate t, PmtActivityBudget q, int redeemed) {
        boolean platform = PmtActivity.PLATFORM_ENTITY.equals(t.getEntityNo());
        return new OpsCouponVO(t.getTemplateNo(), t.getTitle(), percent(t) ? DISCOUNT : FULL_CUT,
                t.couponStatus(), t.getBenefitValue(), nz(t.getMinAmountMinor()), t.getFunder(),
                platform ? null : t.getEntityNo(), millis(t.getValidFrom()), millis(t.getValidUntil()),
                nz(q.getBudgetLimitMinor()), amount(t, q.getBudgetUsedMinor()), Math.toIntExact(q.getQuotaUsed()), redeemed,
                t.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                t.getArchivedAt() == null ? null : millis(t.getArchivedAt()), Math.toIntExact(q.getQuotaLimit()),
                q.getPerUserLimit(), nz(t.getBenefitCapMinor()), t.getDocumentNo());
    }

    /** 折扣券减多少要看订单，按封顶算出来的不是「已发放金额」，报 0 */
    private static long amount(EntTemplate t, long exposure) {
        return percent(t) ? 0L : exposure;
    }

    private static boolean percent(EntTemplate t) {
        return PmtCoupon.PERCENT.equals(t.getBenefitMode());
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static long millis(LocalDateTime t) {
        return t.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
