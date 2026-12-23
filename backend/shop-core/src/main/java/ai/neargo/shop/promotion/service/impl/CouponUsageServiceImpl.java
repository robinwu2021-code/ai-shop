package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponUsageVO;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.service.CouponUsageService;
import ai.neargo.shop.spi.user.PersonPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 核销记录，读会员营销库 {@code ent_usage}。 */
@Service
public class CouponUsageServiceImpl implements CouponUsageService {

    private static final String TENANT = "MAIN";

    private final EntUsageMapper usages;
    private final EntInstanceMapper instances;
    private final PersonPort people;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final ObjectMapper json;

    public CouponUsageServiceImpl(EntUsageMapper usages, EntInstanceMapper instances, PersonPort people,
            CoreMarketingDocumentNumbers documentNumbers, ObjectMapper json) {
        this.usages = usages;
        this.instances = instances;
        this.people = people;
        this.documentNumbers = documentNumbers;
        this.json = json;
    }

    @Override
    public PageData<CouponUsageVO> list(String entityNo, String couponNo, String storeNo, Long from, Long to,
                                        long page, long size) {
        return DataScopeContext.executeWithoutScope(() -> {
            Page<EntUsage> found = usages.selectPage(Page.of(page, size), Wrappers.<EntUsage>lambdaQuery()
                    .eq(EntUsage::getTenantNo, TENANT)
                    .eq(EntUsage::getEntityNo, entityNo)
                    // 用余额付款也记使用记录，但不是优惠
                    .and(q -> q.isNull(EntUsage::getAssetKind).or()
                            .ne(EntUsage::getAssetKind, EntTemplate.STORED_VALUE))
                    // 退回另记的那一行不单列：原行上有退回时刻
                    .eq(EntUsage::getUsageType, EntUsage.USE)
                    .eq(EntUsage::getPromoType, EntUsage.ENTITLEMENT)
                    .eq(storeNo != null, EntUsage::getStoreNo, storeNo)
                    .ge(from != null, EntUsage::getOccurredAt, from == null ? null : utc(from))
                    .lt(to != null, EntUsage::getOccurredAt, to == null ? null : utc(to))
                    .apply(couponNo != null, "instance_no IN (SELECT i.instance_no FROM ent_instance i "
                            + "JOIN ent_template t ON t.tenant_no=i.tenant_no AND t.version_no=i.template_version_no "
                            + "WHERE i.tenant_no={0} AND t.template_no={1})", TENANT, couponNo)
                    .orderByDesc(EntUsage::getOccurredAt).orderByDesc(EntUsage::getId));
            return PageData.of(views(found.getRecords()), found.getTotal(), page, size);
        });
    }

    private List<CouponUsageVO> views(List<EntUsage> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, EntInstance> held = documentNumbers.load(DocumentType.MARKETING_USER_COUPON, "PMT", "ent_instance",
                        instances.selectList(Wrappers.<EntInstance>lambdaQuery().eq(EntInstance::getTenantNo, TENANT)
                                .in(EntInstance::getInstanceNo, rows.stream().map(EntUsage::getInstanceNo).toList())),
                        EntInstance::getInstanceNo, EntInstance::setDocumentNo).stream()
                .collect(Collectors.toMap(EntInstance::getInstanceNo, Function.identity()));
        Map<String, String> phones = new HashMap<>();
        return rows.stream().map(u -> {
            EntInstance i = held.get(u.getInstanceNo());
            return new CouponUsageVO(u.getUsageNo(), json.readValue(i.getRuleSnapshot(), CouponRule.class).templateNo(),
                    u.getTitle(), u.getInstanceNo(), i.getDocumentNo(),
                    phones.computeIfAbsent(u.getUserNo(), no -> people.findByUser(no)
                            .map(PersonPort.PersonView::phoneMasked).orElse(null)),
                    u.getRedeemMode(), u.getStoreNo(), u.getOperatorNo(), u.getUnits(), u.getAmountMinor(),
                    u.getCurrency(), u.getSourceOrderNo(), millis(u.getOccurredAt()),
                    u.getRevertedAt() == null ? null : millis(u.getRevertedAt()));
        }).toList();
    }

    private static LocalDateTime utc(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static long millis(LocalDateTime t) {
        return t.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
