package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 下单模块：先付的批次付清后受理（BOUND → ACCEPTED）。
 *
 * <p>原来写在结帐服务里、和锁结帐单同一个事务。结帐单「已结清」是终态，调用方在锁外确认就够了；
 * 受理只写下单模块的表，在批次表所在库的事务里做，并在同一个事务里发受理事件。
 * 中途断掉（结帐单已结清、批次还没受理）时，顾客再点一次完成付款就会补上，和原来一样。
 */
public final class PrepaidBatchAcceptance {
    private static final Logger LOG = LoggerFactory.getLogger(PrepaidBatchAcceptance.class);

    private final OrderBatchLock lock;
    private final CoreOrderBindingMapper bindings;
    private final OrderBatchMapper batches;
    private final SettlementMapper returnsRead;
    private final SalesQuotaClaimService quotas;
    private final OutboxPublisher publisher;
    private final Clock clock;

    /**
     * @param returnsRead 只用来数这批有没有本地退菜（{@code localReturnCount}，只读）
     * @param orderManager 批次表所在库的事务管理器
     */
    public PrepaidBatchAcceptance(OrderBatchMapper batches, CoreOrderBindingMapper bindings,
            SettlementMapper returnsRead, SalesQuotaClaimService quotas, OutboxPublisher publisher, Clock clock,
            PlatformTransactionManager orderManager) {
        this.lock = new OrderBatchLock(batches, orderManager);
        this.bindings = bindings;
        this.batches = batches;
        this.returnsRead = returnsRead;
        this.quotas = quotas;
        this.publisher = publisher;
        this.clock = clock;
    }

    /** 受理；已经受理过的直接返回。{@code orderNo}、{@code subOrderNo} 是零售的根单与门店订单号，写进受理事件。 */
    public FnbOrderBatch accept(FnbOrderBatch batch, String orderNo, String subOrderNo) {
        var accepted = lock.hold(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), null, locked -> {
            if (bindings.selectCount(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                    .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                    .eq(FnbCoreOrderBinding::getEntityNo, locked.getEntityNo())
                    .eq(FnbCoreOrderBinding::getBatchNo, locked.getBatchNo())
                    .eq(FnbCoreOrderBinding::getStatus, "BOUND")) == 0) throw conflict();
            if ("ACCEPTED".equals(locked.getStatus())) return locked;
            if (!"BOUND".equals(locked.getStatus())
                    || returnsRead.localReturnCount(locked.getEntityNo(), locked.getBatchNo()) != 0)
                throw conflict();
            locked.setStatus("ACCEPTED");
            locked.setAcceptedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
            if (batches.updateById(locked) != 1) throw conflict();
            publisher.publish(new DiningOrderAccepted(locked.getBatchNo(), locked.getEntityNo(),
                            locked.getStoreNo(), locked.getCheckNo(), orderNo, subOrderNo, locked.getBusinessDate(),
                            locked.getFulfillment(), locked.getAcceptedAt().toInstant(ZoneOffset.UTC)),
                    new PublishOptions("FOOD:BATCH:" + locked.getBatchNo(), 1));
            return locked;
        });
        consumeQuota(accepted);
        return accepted;
    }

    /** 限量记录和批次不在一个库：受理提交后再转已用，没做成的由恢复作业按「批次已受理、占用还在」补。 */
    private void consumeQuota(FnbOrderBatch accepted) {
        try {
            quotas.consume(accepted.getEntityNo(), accepted.getStoreNo(), accepted.getBatchNo());
        } catch (RuntimeException later) {
            LOG.warn("[food] 批次 {} 已受理，限量转已用没成，交给恢复作业", accepted.getBatchNo(), later);
        }
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
