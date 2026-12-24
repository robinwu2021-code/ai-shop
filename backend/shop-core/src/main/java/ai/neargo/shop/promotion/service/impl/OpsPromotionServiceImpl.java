package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import ai.neargo.shop.promotion.dto.OpsPromotionVOs.OpsActivityVO;
import ai.neargo.shop.promotion.dto.OpsPromotionVOs.OpsCouponVO;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.OpsPromotionService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class OpsPromotionServiceImpl implements OpsPromotionService {
    @org.springframework.beans.factory.annotation.Autowired
    private CoreMarketingDocumentNumbers documentNumbers;


    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(OpsPromotionServiceImpl.class);

    /** 单张优惠超过它就标出来。50 元 —— 社区生鲜的客单价在几十块，这个数已经很大了 */
    private static final long HIGH_VALUE_MINOR = 5_000L;
    /** 剩余不足这个比例就提醒 */
    private static final double TIGHT = 0.1d;

    private final CouponTemplateService coupons;
    private final ActivityMapper activityMapper;
    private final MerchantActivityScopes scopes;
    private final MerchantQueryPort merchantPort;
    private final AuditLogPort auditLogPort;

    public OpsPromotionServiceImpl(CouponTemplateService coupons, ActivityMapper activityMapper,
                                   MerchantActivityScopes scopes,
                                   MerchantQueryPort merchantPort, AuditLogPort auditLogPort) {
        this.coupons = coupons;
        this.activityMapper = activityMapper;
        this.scopes = scopes;
        this.merchantPort = merchantPort;
        this.auditLogPort = auditLogPort;
    }

    @Override
    public List<OpsCouponVO> coupons(String entityNo) {
        // 带着数据域查：配了「只看某商家」的运营，在这一页也只看到那几家
        return coupons.ofMerchants(entityNo).stream().map(this::vo).toList();
    }

    @Override
    public List<OpsActivityVO> activities(String entityNo) {
        /*
         * 接数据域（2026-08-31）—— 与上面的 `coupons` 同一个理由，只是晚了两天。
         * 两个方法紧挨着、两页长得一样，而券那页已经生效、活动这页没有：
         * **人会从其中一页得出「已经接了」的结论**，这比整体都没接更难发现。
         *
         * `entityNo` 参数仍然保留：它是运营主动筛某一家，与数据域是两回事
         * （数据域答「你能看到哪些」，参数答「你现在想看哪一家」）。
         */
        List<PmtActivity> rows = documentNumbers.load(ai.neargo.shop.numbering.DocumentType.MARKETING_ACTIVITY, "PMT", "pmt_activity", activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery()
                        .eq(entityNo != null && !entityNo.isBlank(),
                                PmtActivity::getEntityNo, entityNo)
                        // 这一页是「商家的活动会不会失控」；平台活动在「平台活动」那一栏看（s29 · s30）
                        .ne(PmtActivity::getOwner, PmtActivity.OWNER_PLATFORM)
                        .isNull(PmtActivity::getDraftSnapshot)
                        .orderByDesc(PmtActivity::getId)), PmtActivity::getActivityNo, PmtActivity::setDocumentNo);
        // 商品范围一次查全，再按活动号数；逐个活动查是 N 次往返
        Map<String, List<PmtActivityGoods>> goods = scopes.goods(rows.stream().map(PmtActivity::getActivityNo).toList())
                .stream().collect(Collectors.groupingBy(PmtActivityGoods::getActivityNo));
        return rows.stream().map(a -> vo(a, goods.getOrDefault(a.getActivityNo(), List.of())))
                // 常驻无门槛直减置顶（P7）：它们是最容易出现「被薅」的一类，运营要一眼找到
                .sorted(java.util.Comparator.comparing(
                        (OpsActivityVO v) -> !v.flags().contains(FLAG_ALWAYS_ON_FREE_CUT)))
                .toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public OpsActivityVO stop(String activityNo, String reason, String operatorNo) {
        if (reason == null || reason.trim().length() < 4) {
            // 平台停掉商家的活动是单方面动作，不给理由等于让他去猜
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return DataScopeContext.executeWithoutScope(() -> {
            /*
             * **停活动这一处保留绕过**，与列表不同：它后面要写 pmt_activity_goods
             * 与审计，而那两张表上没有 MERCHANT 锚点 —— 半接不接会让停到一半失败。
             * 归属由上面 `activities` 那一页保证：看不到的活动，运营拿不到它的单号。
             */
            PmtActivity a = documentNumbers.loadOne(ai.neargo.shop.numbering.DocumentType.MARKETING_ACTIVITY, "PMT", "pmt_activity", activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                    .eq(PmtActivity::getActivityNo, activityNo).isNull(PmtActivity::getDraftSnapshot).last("limit 1")), PmtActivity::getActivityNo, PmtActivity::setDocumentNo);
            if (a == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            if (PmtActivity.ENDED.equals(a.getStatus())) {
                throw BizException.of(ErrorCode.ACTIVITY_ENDED_IMMUTABLE);
            }
            a.setStatus(PmtActivity.ENDED);
            /*
             * ended_reason 记 MANUAL 而不是新造一个「平台停的」——
             * 商家那边的界面已经会显示它，多一个取值就要多改一处端上文案。
             * 「谁停的、为什么」在审计里，那才是要追责时看的地方。
             */
            a.setEndedReason(PmtActivity.ENDED_MANUAL);
            activityMapper.updateById(a);
            auditLogPort.record("ACTIVITY_FORCE_STOP", activityNo,
                    "平台强制停止，原因：" + reason.trim());
            log.info("[活动] {} 被平台停止 by {}，原因：{}", activityNo, operatorNo, reason);
            return vo(a, scopes.goods(List.of(activityNo)));
        });
    }

    private OpsCouponVO vo(CouponTemplateService.OwnedCoupon owned) {
        CouponVO c = owned.coupon();
        long per = CouponSaveRules.maxPerCoupon(c.benefitMode(), c.benefitValue(), c.benefitCapMinor(), c.timesTotal());

        /*
         * 异常标记：**平台要在出事之前看见**。
         * 这几条都不阻止商家（建券那一步已经拦过一轮硬性的），只是排在一起时能一眼看出
         * 「谁家的券可能会失控」—— 商家自己看不出来，他只看得到他那一张。
         */
        List<String> flags = new ArrayList<>();
        if (nz(c.budgetMinor()) <= 0) {
            flags.add("NO_BUDGET");
        }
        if (c.totalCount() == null) {
            flags.add("UNLIMITED");
        }
        if (per >= HIGH_VALUE_MINOR) {
            flags.add("HIGH_VALUE");
        }
        if (c.totalCount() != null && c.totalCount() > 0
                && (c.totalCount() - c.receivedCount()) <= c.totalCount() * TIGHT) {
            flags.add("NEARLY_OUT");
        }
        return new OpsCouponVO(c.couponNo(), owned.entityNo(), entityName(owned.entityNo()),
                c.title(), c.benefitMode(), nz(c.benefitValue()), c.benefitCapMinor(),
                c.totalCount(), c.receivedCount(), c.budgetMinor(),
                c.maxExposureMinor(), c.status(), flags).withDocumentNo(c.documentNo());
    }

    static final String FLAG_ALWAYS_ON_FREE_CUT = "ALWAYS_ON_FREE_CUT";

    /** 关单退回的份数（P4）。setter 注入：构造器被测试直接 new 过 */
    private EntUsageMapper usages;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUsages(EntUsageMapper usages) {
        this.usages = usages;
    }

    private OpsActivityVO vo(PmtActivity a, List<PmtActivityGoods> goods) {
        int audiences = scopes.audience(java.util.List.of(a.getActivityNo())).size();
        List<String> flags = new ArrayList<>();
        boolean capped = a.getQuota() != null || nz(a.getBudgetAmount()) > 0;
        if (PmtActivity.ALWAYS_ON.equals(a.getScheduleType()) && !capped) {
            // 建活动那一步已经拦住了新的，但存量或改过的可能漏网
            flags.add("ALWAYS_ON_UNCAPPED");
        }
        if (a.getQuota() != null && a.getQuota() > 0
                && (a.getQuota() - nz(a.getQuotaUsed())) <= a.getQuota() * TIGHT) {
            flags.add("QUOTA_NEARLY_OUT");
        }
        if (PmtActivity.ENDED_QUOTA.equals(a.getEndedReason())) {
            flags.add("ENDED_BY_QUOTA");
        }
        if (PmtActivity.ALWAYS_ON.equals(a.getScheduleType())
                && (a.getTriggerType() == null || PmtActivity.TRIGGER_NONE.equals(a.getTriggerType()))
                && PmtActivity.BENEFIT_CUT.equals(a.getBenefitType())) {
            flags.add(FLAG_ALWAYS_ON_FREE_CUT);
        }
        return new OpsActivityVO(a.getActivityNo(), a.getEntityNo(), entityName(a.getEntityNo()),
                a.getName(), a.getTriggerType(), a.getBenefitType(), a.getScheduleType(),
                a.getQuota(), nz(a.getQuotaUsed()), a.getBudgetAmount(), nz(a.getBudgetUsedAmount()),
                audiences, a.getStatus(), a.getEndedReason(), flags,
                usages == null ? 0 : usages.returnedOrders(a.getActivityNo()),
                a.getStoreNo(), UtcTime.millis(a.getStartAt()), UtcTime.millis(a.getEndAt()),
                count(goods, PmtActivityGoods.GOODS), count(goods, PmtActivityGoods.CATEGORY), a.getDocumentNo());
    }

    private static int count(List<PmtActivityGoods> goods, String scopeType) {
        return (int) goods.stream().filter(g -> scopeType.equals(g.getScopeType())).count();
    }

    private String entityName(String entityNo) {
        return entityNo == null ? null
                : merchantPort.find(entityNo).map(MerchantQueryPort.MerchantBrief::merchantName)
                        .orElse(entityNo);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nzL(Long v) {
        return v == null ? 0L : v;
    }
}
