package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.service.support.TableOccupancyOperations.PrepayTransfer;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 先付换桌的下单一步：批次的桌号改到新桌，没处理的点单异常一起改，同一事务通知后厨与两桌的端。 */
public final class PrepayBatchTables {
    private final OrderBatchMapper batches;
    private final OrderExceptionMapper exceptions;
    private final OutboxPublisher events;
    private final TransactionTemplate tx;

    public PrepayBatchTables(OrderBatchMapper batches, OrderExceptionMapper exceptions, OutboxPublisher events,
            PlatformTransactionManager manager) {
        this.batches = batches;
        this.exceptions = exceptions;
        this.events = events;
        this.tx = new TransactionTemplate(manager);
    }

    /** 还在原桌的那几批改到新桌；已经改过的不再动、不再通知。 */
    public void move(PrepayTransfer transfer, List<String> batchNos) {
        tx.executeWithoutResult(status -> {
            var moved = batchNos.stream().filter(no -> batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                    .eq(FnbOrderBatch::getEntityNo, transfer.entityNo())
                    .eq(FnbOrderBatch::getBatchNo, no)
                    .and(w -> w.eq(FnbOrderBatch::getTableNo, transfer.fromTableNo())
                            .or().isNull(FnbOrderBatch::getTableNo))
                    .setSql("version=version+1")
                    .set(FnbOrderBatch::getTableNo, transfer.toTableNo())
                    .set(FnbOrderBatch::getUpdatedBy, transfer.operatorNo())
                    .set(FnbOrderBatch::getUpdatedAt, LocalDateTime.now())) == 1).toList();
            if (moved.isEmpty()) {
                return;
            }
            exceptions.update(null, Wrappers.<FnbOrderException>lambdaUpdate()
                    .eq(FnbOrderException::getEntityNo, transfer.entityNo())
                    .in(FnbOrderException::getBatchNo, moved)
                    .eq(FnbOrderException::getStatus, "OPEN")
                    .setSql("version=version+1")
                    .set(FnbOrderException::getTableNo, transfer.toTableNo())
                    .set(FnbOrderException::getUpdatedAt, LocalDateTime.now()));
            // 换台单按编号去重：补移的那次要另取一个，否则后厨收不到
            String number = transfer.batchNos().isEmpty() ? transfer.operationNo() : BizKey.next("FOPR");
            events.publish(new FoodPrepayTableMoved(transfer.entityNo(), transfer.storeNo(), number, moved,
                    transfer.fromTableNo(), transfer.toTableNo()),
                    new PublishOptions("FOOD_TABLE:" + transfer.fromTableNo(), 1));
        });
    }
}
