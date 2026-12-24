package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO.SkipReason;
import ai.neargo.shop.promotion.dto.OpsPromotionVOs.OpsCouponIssueVO;
import ai.neargo.shop.promotion.entity.EntIssueBatch;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntIssueBatchMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.service.CouponGrantService.DirectTarget;
import ai.neargo.shop.promotion.service.OpsCouponIssueService;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 见 {@link OpsCouponIssueService}。 */
@Service
public class OpsCouponIssueServiceImpl implements OpsCouponIssueService {

    private static final String TENANT = "MAIN";

    private final EntIssueBatchMapper batches;
    private final EntTemplateMapper templates;
    private final MerchantQueryPort merchants;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final ObjectMapper json;

    public OpsCouponIssueServiceImpl(EntIssueBatchMapper batches, EntTemplateMapper templates,
            MerchantQueryPort merchants, CoreMarketingDocumentNumbers documentNumbers, ObjectMapper json) {
        this.batches = batches;
        this.templates = templates;
        this.merchants = merchants;
        this.documentNumbers = documentNumbers;
        this.json = json;
    }

    @Override
    public PageData<OpsCouponIssueVO> list(String entityNo, String couponNo, long page, long size) {
        // 带着数据域查：别家的券与不存在的券一样，都是没有记录
        List<String> versions = couponNo == null ? List.of() : templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                        .select(EntTemplate::getVersionNo).eq(EntTemplate::getTenantNo, TENANT)
                        .eq(EntTemplate::getTemplateNo, couponNo)).stream().map(EntTemplate::getVersionNo).toList();
        if (couponNo != null && versions.isEmpty()) {
            return PageData.empty(page, size);
        }
        Page<EntIssueBatch> found = batches.selectPage(Page.of(page, size), Wrappers.<EntIssueBatch>lambdaQuery()
                .eq(EntIssueBatch::getTenantNo, TENANT)
                .in(EntIssueBatch::getIssueMode, EntIssueBatch.SINGLE_USER, PmtCoupon.ISSUE_TARGETED)
                .eq(entityNo != null, EntIssueBatch::getEntityNo, entityNo)
                .in(couponNo != null, EntIssueBatch::getTemplateVersionNo, versions)
                .orderByDesc(EntIssueBatch::getId));
        return PageData.of(views(found.getRecords()), found.getTotal(), page, size);
    }

    private List<OpsCouponIssueVO> views(List<EntIssueBatch> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        // 批次已经按数据域裁过，下面只是给这几行补券名、单据号
        return DataScopeContext.executeWithoutScope(() -> {
            documentNumbers.load(DocumentType.MARKETING_COUPON_ISSUE, "PMT", "ent_issue_batch", rows,
                    EntIssueBatch::getBatchNo, EntIssueBatch::setDocumentNo);
            // 券名取发放那一版的：之后改名，这条记录仍读得懂
            Map<String, EntTemplate> versions = templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                            .eq(EntTemplate::getTenantNo, TENANT).in(EntTemplate::getVersionNo,
                                    rows.stream().map(EntIssueBatch::getTemplateVersionNo).distinct().toList()))
                    .stream().collect(Collectors.toMap(EntTemplate::getVersionNo, Function.identity()));
            Map<String, String> names = new HashMap<>();
            return rows.stream().map(b -> view(b, versions.get(b.getTemplateVersionNo()),
                    names.computeIfAbsent(b.getEntityNo(), no -> merchants.find(no)
                            .map(MerchantQueryPort.MerchantBrief::merchantName).orElse(null)))).toList();
        });
    }

    private OpsCouponIssueVO view(EntIssueBatch b, EntTemplate t, String entityName) {
        // 同一列按发放方式存两种形状：发给一个人的是对象和说明，按人群发的是受众项
        boolean single = EntIssueBatch.SINGLE_USER.equals(b.getIssueMode());
        String snapshot = b.getAudienceSnapshot();
        return new OpsCouponIssueVO(b.getBatchNo(), b.getDocumentNo(), t.getTemplateNo(), t.getTitle(),
                b.getEntityNo(), entityName, b.getIssueMode(),
                single ? json.readValue(snapshot, DirectTarget.class).targetDesc() : null,
                b.getSegmentNo(),
                single || snapshot == null ? List.of() : List.of(json.readValue(snapshot, AudienceItem[].class)),
                b.getPlannedCount(), b.getIssuedCount(), b.getSkippedCount(),
                List.of(json.readValue(b.getSkipReasons(), SkipReason[].class)),
                b.getMaxExposureAmount(), b.getCurrency(), b.getOperatorNo(),
                b.getIssuedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }
}
