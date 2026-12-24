package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs.CustomerCoupon;
import ai.neargo.shop.promotion.dto.CouponVOs.HeldCoupon;
import ai.neargo.shop.promotion.dto.CouponVOs.MyCouponVO;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.service.CouponWalletService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 领券中心与券包。这些表按商家登记数据域，而会话是顾客，所以绕开数据域、按用户号查。 */
@Service
public class CouponWalletServiceImpl implements CouponWalletService {

    private static final String TENANT = "MAIN";
    private static final List<String> KINDS = List.of(EntTemplate.ORDER_COUPON, EntTemplate.STORE_EXCHANGE,
            EntTemplate.PAID_CARD);

    private final EntTemplateMapper templates;
    private final PmtActivityBudgetMapper quotas;
    private final EntInstanceMapper instances;
    private final MerchantQueryPort merchants;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final ObjectMapper json;

    public CouponWalletServiceImpl(EntTemplateMapper templates, PmtActivityBudgetMapper quotas,
            EntInstanceMapper instances, MerchantQueryPort merchants, CoreMarketingDocumentNumbers documentNumbers,
            ObjectMapper json) {
        this.templates = templates;
        this.quotas = quotas;
        this.instances = instances;
        this.merchants = merchants;
        this.documentNumbers = documentNumbers;
        this.json = json;
    }

    @Override
    public List<CustomerCoupon> center(String userNo) {
        LocalDateTime now = now();
        return DataScopeContext.executeWithoutScope(() -> {
            List<EntTemplate> rows = templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                    .eq(EntTemplate::getTenantNo, TENANT)
                    .eq(EntTemplate::getKind, EntTemplate.ORDER_COUPON)
                    .eq(EntTemplate::getStatus, EntTemplate.ACTIVE)
                    .eq(EntTemplate::getIssuePaused, 0)
                    .isNull(EntTemplate::getArchivedAt)
                    .like(EntTemplate::getAllowedIssueModes, '"' + PmtCoupon.ISSUE_CENTER + '"')
                    .in(EntTemplate::getBenefitMode, PmtCoupon.CASH, PmtCoupon.PERCENT)
                    .and(w -> w.eq(EntTemplate::getValidityMode, PmtCoupon.RELATIVE)
                            .or(x -> x.le(EntTemplate::getValidFrom, now).gt(EntTemplate::getValidUntil, now)))
                    .orderByDesc(EntTemplate::getId));
            if (rows.isEmpty()) {
                return List.of();
            }
            documentNumbers.load(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template", rows,
                    EntTemplate::getTemplateNo, EntTemplate::setDocumentNo);
            // 每张券的总量行，加上这个人自己的计数行
            Map<String, List<PmtActivityBudget>> quota = quotas.selectList(Wrappers.<PmtActivityBudget>lambdaQuery()
                            .eq(PmtActivityBudget::getTenantNo, TENANT)
                            .eq(PmtActivityBudget::getTargetType, PmtActivityBudget.TEMPLATE)
                            .in(PmtActivityBudget::getTargetNo, rows.stream().map(EntTemplate::getTemplateNo).toList())
                            .and(w -> w.eq(PmtActivityBudget::getQuotaDimension, "TOTAL")
                                    .or(userNo != null, x -> x.eq(PmtActivityBudget::getUserNo, userNo))))
                    .stream().collect(Collectors.groupingBy(PmtActivityBudget::getTargetNo));
            return rows.stream().map(t -> offer(t, quota.get(t.getTemplateNo()))).toList();
        });
    }

    private static CustomerCoupon offer(EntTemplate t, List<PmtActivityBudget> quota) {
        PmtActivityBudget total = quota.stream().filter(q -> "TOTAL".equals(q.getQuotaDimension())).findFirst().orElseThrow();
        long mine = quota.stream().filter(q -> q != total).mapToLong(PmtActivityBudget::getQuotaUsed).sum();
        int remain = total.getQuotaLimit() == null ? Integer.MAX_VALUE
                : (int) Math.max(0L, total.getQuotaLimit() - total.getQuotaUsed() - total.getQuotaHeld());
        return new CustomerCoupon(t.getTemplateNo(), t.getTitle(), t.getBenefitMode(), t.getBenefitValue(),
                nz(t.getBenefitCapMinor()), nz(t.getMinAmountMinor()), t.getEntityNo(), t.getFunder(),
                millis(t.getValidFrom()), millis(t.getValidUntil()), t.getValidDays(), remain,
                mine >= total.getPerUserLimit(), PmtCoupon.ACTIVE, t.getDocumentNo());
    }

    @Override
    public List<HeldCoupon> held(String userNo) {
        LocalDateTime now = now();
        return rows(userNo, null).stream().map(i -> held(i, now)).filter(Objects::nonNull).toList();
    }

    @Override
    public HeldCoupon held(String userNo, String userCouponNo) {
        List<EntInstance> rows = rows(userNo, userCouponNo);
        if (rows.isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return held(rows.getFirst(), now());
    }

    private HeldCoupon held(EntInstance i, LocalDateTime now) {
        CouponRule r = json.readValue(i.getRuleSnapshot(), CouponRule.class);
        if (!r.payable()) {
            return null;
        }
        long until = millis(i.getEffectiveUntil());
        CustomerCoupon coupon = new CustomerCoupon(r.templateNo(), r.title(), r.benefitMode(), r.benefitValue(),
                nz(r.benefitCapMinor()), nz(r.minAmountMinor()), i.getEntityNo(), r.funder(),
                millis(i.getEffectiveFrom()), until, null, 0, true, PmtCoupon.ACTIVE);
        return new HeldCoupon(i.getInstanceNo(), coupon, i.walletStatus(now), i.usableAt(now),
                millis(i.getActivationAt()), i.getUsedAt() == null ? null : millis(i.getUsedAt()), until, i.getDocumentNo());
    }

    @Override
    public List<MyCouponVO> all(String userNo) {
        LocalDateTime now = now();
        Map<String, String> names = new HashMap<>();
        return rows(userNo, null).stream().map(i -> {
            CouponRule r = json.readValue(i.getRuleSnapshot(), CouponRule.class);
            boolean storeCode = PmtCoupon.REDEEM_STORE_CODE.equals(r.redeemMode());
            return new MyCouponVO(i.getInstanceNo(), r.templateNo(), r.title(), benefitText(r), i.getEntityNo(),
                    // 码只给到店券：下单抵扣的券显示一个码，顾客会拿着它去店里问
                    r.redeemMode(), storeCode ? i.getInstanceNo().substring(EntInstance.STORE_CODE_PREFIX.length()) : null,
                    r.minAmountMinor(), i.getTotalUnits(), i.getTotalUnits() - i.getRemainingUnits(),
                    i.getRemainingUnits() - i.getReservedUnits(), millis(i.getEffectiveUntil()), i.walletStatus(now),
                    i.usableAt(now), names.computeIfAbsent(i.getEntityNo(), no -> merchants.find(no)
                            .map(MerchantQueryPort.MerchantBrief::merchantName).orElse(null)),
                    r.scopeType(), i.getDocumentNo());
        }).toList();
    }

    private List<EntInstance> rows(String userNo, String userCouponNo) {
        return DataScopeContext.executeWithoutScope(() -> documentNumbers.load(DocumentType.MARKETING_USER_COUPON, "PMT",
                "ent_instance", instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                        .eq(EntInstance::getTenantNo, TENANT)
                        .eq(EntInstance::getUserNo, userNo)
                        .in(EntInstance::getKind, KINDS)
                        .eq(userCouponNo != null, EntInstance::getInstanceNo, userCouponNo)
                        .ne(EntInstance::getStatus, EntInstance.REVOKED)
                        .orderByDesc(EntInstance::getId)), EntInstance::getInstanceNo, EntInstance::setDocumentNo));
    }

    /** 券面上那句话，跟请求语言走：折扣要说几折，兑换要说换什么 */
    static String benefitText(CouponRule r) {
        return switch (r.benefitMode()) {
            case PmtCoupon.GIFT -> Messages.get("coupon.benefit.gift", r.benefitRef());
            case PmtCoupon.PERCENT -> Messages.get("coupon.benefit.percent", plain(r.benefitValue(), 3));
            case EntTemplate.SERVICE_UNITS -> Messages.get("coupon.benefit.times");
            case PmtCoupon.FREE_SHIP -> Messages.get("coupon.benefit.free_ship");
            // 早先发出的券没记币别，按两位小数
            default -> Messages.get("coupon.benefit.cash", plain(r.benefitValue(),
                    r.currency() == null ? 2 : Currency.getInstance(r.currency()).getDefaultFractionDigits()));
        };
    }

    /** 去掉多余的 0：2000 分写「20」，不写「20.0」 */
    private static String plain(long value, int scale) {
        return BigDecimal.valueOf(value, scale).stripTrailingZeros().toPlainString();
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static long millis(LocalDateTime t) {
        return t == null ? 0L : t.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
