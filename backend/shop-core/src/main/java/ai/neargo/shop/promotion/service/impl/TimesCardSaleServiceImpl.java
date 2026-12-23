package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.entity.EntGrant;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponGrantService.SoldCards;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.CardLine;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.OrderFact;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 见 {@link TimesCardSaleService}（TDD-次卡定义售卖扣次退次 §2.2、§2.3）。 */
@Service
public class TimesCardSaleServiceImpl implements TimesCardSaleService {

    private static final Logger log = LoggerFactory.getLogger(TimesCardSaleServiceImpl.class);
    private static final String TENANT = "MAIN";

    private final EntTemplateMapper templates;
    private final EntGrantMapper grants;
    private final EntInstanceMapper instances;
    private final CouponGrantService issuing;
    private final TimesCardOrderPort orders;

    public TimesCardSaleServiceImpl(EntTemplateMapper templates, EntGrantMapper grants, EntInstanceMapper instances,
                                    CouponGrantService issuing, TimesCardOrderPort orders) {
        this.templates = templates;
        this.grants = grants;
        this.instances = instances;
        this.issuing = issuing;
        this.orders = orders;
    }

    @Override
    public void sync(String storeOrderNo) {
        OrderFact order = orders.find(storeOrderNo);
        if (order == null || order.cards().isEmpty() || order.paidAt() == 0) {
            return;
        }
        if (order.userNo() == null) {
            // 建单时会拦，这里只会是以前的单或离线补录的单
            log.warn("[次卡] 这一单没有买家，发不了卡 order={}", storeOrderNo);
            return;
        }
        for (CardLine line : order.cards()) {
            issuing.syncSold(new SoldCards(storeOrderNo, line.lineNo(), line.skuNo(), order.userNo(), order.entityNo(),
                    order.storeNo(), utc(order.orderedAt()), utc(order.paidAt()),
                    order.closed() ? 0 : line.qty() - line.refundedQty()));
        }
    }

    @Override
    public void requireSellable(String entityNo, Collection<String> skuNos, boolean buyerKnown) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (String skuNo : skuNos) {
            EntTemplate card = DataScopeContext.executeWithoutScope(() ->
                    templates.cardSoldBy(TENANT, entityNo, skuNo, now));
            if (card == null) {
                continue;
            }
            boolean over = card.getValidUntil() != null && !now.isBefore(card.getValidUntil());
            if (!PmtCoupon.ACTIVE.equals(card.couponStatus()) || over) {
                throw BizException.of(ErrorCode.TIMES_CARD_NOT_ON_SALE);
            }
            if (!buyerKnown) {
                throw BizException.of(ErrorCode.TIMES_CARD_BUYER_REQUIRED);
            }
        }
    }

    @Override
    public void requireRefundable(String storeOrderNo, Map<String, Integer> lines) {
        DataScopeContext.executeWithoutScope(() -> {
            List<String> grantNos = grants.selectList(Wrappers.<EntGrant>lambdaQuery()
                            .eq(EntGrant::getTenantNo, TENANT).eq(EntGrant::getSourceType, EntGrant.ORDER)
                            .eq(EntGrant::getSourceNo, storeOrderNo)).stream().map(EntGrant::getGrantNo).toList();
            if (grantNos.isEmpty()) {
                return null;
            }
            Map<String, List<EntInstance>> held = instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                            .eq(EntInstance::getTenantNo, TENANT).in(EntInstance::getGrantNo, grantNos)
                            .ne(EntInstance::getStatus, EntInstance.REVOKED)).stream()
                    .collect(Collectors.groupingBy(EntInstance::getGrantNo));
            boolean blocked = lines.isEmpty()
                    ? held.values().stream().flatMap(List::stream).anyMatch(i -> !i.unused())
                    : lines.entrySet().stream().anyMatch(line -> {
                        List<EntInstance> cards = held.getOrDefault(
                                CouponGrantServiceImpl.soldGrantNo(storeOrderNo, line.getKey()), List.of());
                        return !cards.isEmpty()
                                && cards.stream().filter(EntInstance::unused).count() < line.getValue();
                    });
            if (blocked) {
                throw BizException.of(ErrorCode.TIMES_CARD_USED);
            }
            return null;
        });
    }

    private static LocalDateTime utc(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }
}
