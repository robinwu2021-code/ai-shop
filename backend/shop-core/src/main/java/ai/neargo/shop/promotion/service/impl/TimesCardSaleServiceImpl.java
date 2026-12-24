package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.entity.EntGrant;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** 见 {@link TimesCardSaleService}（TDD-次卡定义售卖扣次退次 §2.2、§2.3）。 */
@Service
public class TimesCardSaleServiceImpl implements TimesCardSaleService {

    private static final Logger log = LoggerFactory.getLogger(TimesCardSaleServiceImpl.class);
    private static final String TENANT = "MAIN";
    private static final int RETRY_MINUTES = 30;

    private final EntTemplateMapper templates;
    private final EntGrantMapper grants;
    private final EntInstanceMapper instances;
    private final PmtActivityReservationMapper reservations;
    private final CouponGrantService issuing;
    private final TimesCardOrderPort orders;
    private final ObjectMapper json;

    public TimesCardSaleServiceImpl(EntTemplateMapper templates, EntGrantMapper grants, EntInstanceMapper instances,
                                    PmtActivityReservationMapper reservations, CouponGrantService issuing,
                                    TimesCardOrderPort orders, ObjectMapper json) {
        this.templates = templates;
        this.grants = grants;
        this.instances = instances;
        this.reservations = reservations;
        this.issuing = issuing;
        this.orders = orders;
        this.json = json;
    }

    @Override
    public void sync(String storeOrderNo) {
        OrderFact order = orders.find(storeOrderNo);
        if (order == null || order.cards().isEmpty()
                || order.paidAt() == 0 && !order.closed()) {
            return;
        }
        RuntimeException first = null;
        for (CardLine line : order.cards()) {
            SoldCards sold = sold(order, line, owed(order, line));
            try {
                issuing.syncSold(sold);
            } catch (RuntimeException failed) {
                // 先记下来让商家看得见，别的行照发，最后再抛出去由事件重投
                first = first == null ? failed : first;
                try {
                    issuing.markIssueFailed(sold);
                } catch (RuntimeException unrecorded) {
                    failed.addSuppressed(unrecorded);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    /** 这一行现在该有几张卡 */
    static int owed(OrderFact order, CardLine line) {
        return order.closed() ? 0 : line.qty() - line.refundedQty();
    }

    private static SoldCards sold(OrderFact order, CardLine line, int owed) {
        return new SoldCards(order.storeOrderNo(), line.lineNo(), line.skuNo(), order.userNo(), order.entityNo(),
                order.storeNo(), utc(order.orderedAt()), utc(order.paidAt()), owed);
    }

    @Override
    public void hold(String storeOrderNo) {
        OrderFact order = orders.find(storeOrderNo);
        if (order == null || order.cards().isEmpty() || order.userNo() == null) {
            return;     // 绑了次卡却没有买家的单，前面已经拒绝
        }
        issuing.holdSold(order.cards().stream().map(line -> sold(order, line, line.qty())).toList());
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    order.cards().forEach(line -> issuing.releaseSold(storeOrderNo, line.lineNo()));
                } catch (RuntimeException deferred) {
                    // 订单的结局已定，这里失败不能再影响它；占着的名额由恢复任务收尾
                    log.warn("[次卡] 名额释放延后 order={}", storeOrderNo, deferred);
                }
            }
        });
    }

    @Override
    public int recoverPending(int limit) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<PmtActivityReservation> stuck = DataScopeContext.executeWithoutScope(() ->
                reservations.pendingCards(TENANT, now, limit));
        for (PmtActivityReservation hold : stuck) {
            // 先推后再处理：还没付款的单、处理失败的，下一轮不挡着别的
            DataScopeContext.executeWithoutScope(() ->
                    reservations.deferCard(TENANT, hold.getSourceKey(), now.plusMinutes(RETRY_MINUTES)));
            try {
                if (orders.find(hold.getSourceNo()) == null) {
                    issuing.releaseSold(hold.getSourceNo(),
                            json.readTree(hold.getSourceSnapshot()).path("lineNo").asString());
                } else {
                    sync(hold.getSourceNo());
                }
            } catch (RuntimeException failed) {
                log.warn("[次卡] 名额恢复失败，{} 分钟后再试 order={}", RETRY_MINUTES, hold.getSourceNo(), failed);
            }
        }
        return stuck.size();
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
    public void requireDefined(String entityNo, Collection<String> skuNos) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (String skuNo : skuNos) {
            EntTemplate card = skuNo == null ? null : DataScopeContext.executeWithoutScope(() ->
                    templates.cardSoldBy(TENANT, entityNo, skuNo, now));
            if (card == null || EntTemplate.DISABLED.equals(card.getStatus())) {
                throw BizException.of(ErrorCode.TIMES_CARD_NOT_DEFINED);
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
