package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.TimesCardIssueReason;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardIssueFailureVO;
import ai.neargo.shop.promotion.entity.EntGrant;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.service.CouponGrantService.SoldLine;
import ai.neargo.shop.promotion.service.TimesCardIssueService;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.OrderFact;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 见 {@link TimesCardIssueService}（TDD-次卡定义售卖扣次退次 §8）。发与收都走 {@link TimesCardSaleService#sync}，这里只找单。 */
@Service
public class TimesCardIssueServiceImpl implements TimesCardIssueService {

    private static final Logger log = LoggerFactory.getLogger(TimesCardIssueServiceImpl.class);
    private static final String TENANT = "MAIN";
    private static final int LIST_LIMIT = 200;
    private static final int PAGE = 200;
    /** 刚试过的先放一放，这一轮新记下的也不会马上又试 */
    private static final int RETRY_MINUTES = 5;

    private final EntGrantMapper grants;
    private final EntInstanceMapper instances;
    private final EntTemplateMapper templates;
    private final TimesCardSaleService sales;
    private final TimesCardOrderPort orders;
    private final GoodsQueryPort goods;
    private final ObjectMapper json;

    public TimesCardIssueServiceImpl(EntGrantMapper grants, EntInstanceMapper instances, EntTemplateMapper templates,
                                     TimesCardSaleService sales, TimesCardOrderPort orders, GoodsQueryPort goods,
                                     ObjectMapper json) {
        this.grants = grants;
        this.instances = instances;
        this.templates = templates;
        this.sales = sales;
        this.orders = orders;
        this.goods = goods;
        this.json = json;
    }

    @Override
    public List<TimesCardIssueFailureVO> failures(String entityNo, Collection<String> storeNos) {
        if (storeNos != null && storeNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> views(grants.selectList(Wrappers.<EntGrant>lambdaQuery()
                .eq(EntGrant::getTenantNo, TENANT).eq(EntGrant::getStatus, EntGrant.EXCEPTION)
                .eq(EntGrant::getGrantType, EntGrant.PAID_CARD).eq(EntGrant::getEntityNo, entityNo)
                .in(storeNos != null, EntGrant::getStoreNo, storeNos)
                .orderByDesc(EntGrant::getId).last("LIMIT " + LIST_LIMIT))));
    }

    @Override
    public TimesCardIssueFailureVO retry(String entityNo, Collection<String> storeNos, String issueNo) {
        EntGrant row = require(entityNo, storeNos, issueNo);
        if (EntGrant.EXCEPTION.equals(row.getStatus())) {
            sales.sync(row.getSourceNo());
            row = require(entityNo, storeNos, issueNo);
        }
        EntGrant now = row;
        return DataScopeContext.executeWithoutScope(() -> views(List.of(now))).getFirst();
    }

    /** 只认卖卡的发放记录：别的发放号拿来也当没有 */
    private EntGrant require(String entityNo, Collection<String> storeNos, String issueNo) {
        EntGrant row = DataScopeContext.executeWithoutScope(() -> grants.selectOne(Wrappers.<EntGrant>lambdaQuery()
                .eq(EntGrant::getTenantNo, TENANT).eq(EntGrant::getGrantNo, issueNo)
                .eq(EntGrant::getGrantType, EntGrant.PAID_CARD).eq(EntGrant::getEntityNo, entityNo)));
        if (row == null || storeNos != null && !storeNos.contains(row.getStoreNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private List<TimesCardIssueFailureVO> views(List<EntGrant> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> versions = rows.stream().map(EntGrant::getTemplateVersionNo).filter(Objects::nonNull)
                .distinct().toList();
        Map<String, EntTemplate> cards = versions.isEmpty() ? Map.of()
                : templates.selectList(Wrappers.<EntTemplate>lambdaQuery().eq(EntTemplate::getTenantNo, TENANT)
                        .in(EntTemplate::getVersionNo, versions)).stream()
                        .collect(Collectors.toMap(EntTemplate::getVersionNo, Function.identity()));
        // 正常发出去的不存订单行；重试时别人刚好补发成功，记录也还是原来那条，照样有
        Map<String, String> skuOf = rows.stream().filter(r -> r.getSourceSnapshot() != null).collect(Collectors.toMap(
                EntGrant::getGrantNo, r -> json.readValue(r.getSourceSnapshot(), SoldLine.class).skuNo()));
        Map<String, SkuSnapshot> skus = goods.snapshot(skuOf.values().stream().distinct().toList());
        return rows.stream().map(r -> {
            EntTemplate card = r.getTemplateVersionNo() == null ? null : cards.get(r.getTemplateVersionNo());
            String skuNo = skuOf.get(r.getGrantNo());
            SkuSnapshot sku = skuNo == null ? null : skus.get(skuNo);
            return new TimesCardIssueFailureVO(r.getGrantNo(), r.getSourceNo(), r.getStoreNo(), skuNo,
                    card == null ? null : card.getTemplateNo(),
                    card != null ? card.getTitle() : sku == null ? null : sku.title(), r.getQuantity(),
                    r.getReasonCode() == null ? null : TimesCardIssueReason.valueOf(r.getReasonCode()), r.getStatus(),
                    millis(r.getCreatedAt()), millis(r.getUpdatedAt()));
        }).toList();
    }

    @Override
    public Reissued reissue(Instant paidFrom, Instant paidTo, int limit) {
        int failed = 0;
        List<String> unaligned = unaligned(paidFrom.toEpochMilli(), paidTo.toEpochMilli(), limit);
        List<String> unissued = DataScopeContext.executeWithoutScope(() -> grants.selectList(
                        Wrappers.<EntGrant>lambdaQuery().eq(EntGrant::getTenantNo, TENANT)
                                .eq(EntGrant::getStatus, EntGrant.EXCEPTION)
                                .eq(EntGrant::getGrantType, EntGrant.PAID_CARD)
                                .lt(EntGrant::getUpdatedAt, LocalDateTime.now().minusMinutes(RETRY_MINUTES))
                                // 每试一次更新时间都会变，总发不出去的排到后面，不挡着别的
                                .orderByAsc(EntGrant::getUpdatedAt, EntGrant::getId).last("LIMIT " + limit)))
                .stream().map(EntGrant::getSourceNo).distinct().filter(no -> !unaligned.contains(no)).toList();
        for (List<String> batch : List.of(unaligned, unissued)) {
            for (String orderNo : batch) {
                try {
                    sales.sync(orderNo);
                } catch (RuntimeException e) {
                    // 一单出错不挡着别的单；没发出去的已经留了记录，下一轮再试
                    failed++;
                    log.warn("[次卡] 补发失败，下一轮再试 order={}", orderNo, e);
                }
            }
        }
        return new Reissued(unaligned.size() + unissued.size(), failed);
    }

    /** 处理过的单每一行都有发放记录，下一轮不会再挑出来，所以不用另记处理到哪 */
    private List<String> unaligned(long paidFrom, long paidTo, int limit) {
        List<String> found = new ArrayList<>();
        String after = "";
        while (found.size() < limit) {
            List<OrderFact> page = orders.paidWithCards(paidFrom, paidTo, after, PAGE);
            if (page.isEmpty()) {
                break;
            }
            found.addAll(DataScopeContext.executeWithoutScope(() -> unaligned(page)));
            after = page.getLast().storeOrderNo();
        }
        return found.size() > limit ? found.subList(0, limit) : found;
    }

    private List<String> unaligned(List<OrderFact> page) {
        Map<String, EntGrant> issued = grants.selectList(Wrappers.<EntGrant>lambdaQuery()
                        .eq(EntGrant::getTenantNo, TENANT).eq(EntGrant::getSourceType, EntGrant.ORDER)
                        .in(EntGrant::getSourceNo, page.stream().map(OrderFact::storeOrderNo).toList())).stream()
                .collect(Collectors.toMap(EntGrant::getGrantNo, Function.identity()));
        Map<String, Long> live = issued.isEmpty() ? Map.of()
                : instances.selectList(Wrappers.<EntInstance>lambdaQuery().select(EntInstance::getGrantNo)
                        .eq(EntInstance::getTenantNo, TENANT).in(EntInstance::getGrantNo, issued.keySet())
                        .ne(EntInstance::getStatus, EntInstance.REVOKED)).stream()
                        .collect(Collectors.groupingBy(EntInstance::getGrantNo, Collectors.counting()));
        return page.stream().filter(order -> order.cards().stream().anyMatch(line -> {
            int owed = TimesCardSaleServiceImpl.owed(order, line);
            String grantNo = CouponGrantServiceImpl.soldGrantNo(order.storeOrderNo(), line.lineNo());
            // 没发过而该发，或发过而该收；没发出去的有记录，另一条路重试
            return issued.containsKey(grantNo) ? live.getOrDefault(grantNo, 0L) > owed : owed > 0;
        })).map(OrderFact::storeOrderNo).toList();
    }

    private static long millis(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
