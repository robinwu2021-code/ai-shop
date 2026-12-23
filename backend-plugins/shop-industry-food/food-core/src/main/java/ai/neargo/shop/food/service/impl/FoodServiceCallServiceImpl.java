package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.spi.FoodCustomerCalled;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 顾客叫人。每次受理在操作记录里留一行（谁、哪桌、几点），同一事务发 {@code CUSTOMER_CALL}，由门店通知按规则播给服务员。
 * 去重也看这一行：锁住这桌最早的有效会话再查，同桌两个人同时点也只受理一次。
 */
public class FoodServiceCallServiceImpl implements FoodServiceCallService {
    static final Duration REPEAT = Duration.ofSeconds(60);
    private static final String OBJECT = "TABLE_CALL";

    private final FoodTableViewService tables;
    private final GuestSessionMapper sessions;
    private final OrderBatchMapper batches;
    private final PrepayDiningBatches prepaid;
    private final OperationReceiptMapper actions;
    private final OutboxPublisher publisher;
    private final TransactionTemplate write;
    private final Clock clock;

    public FoodServiceCallServiceImpl(FoodTableViewService tables, GuestSessionMapper sessions,
            OrderBatchMapper batches, PrepayDiningBatches prepaid, OperationReceiptMapper actions,
            OutboxPublisher publisher, PlatformTransactionManager manager, Clock clock) {
        this.tables = tables;
        this.sessions = sessions;
        this.batches = batches;
        this.prepaid = prepaid;
        this.actions = actions;
        this.publisher = publisher;
        this.write = new TransactionTemplate(manager);
        this.clock = clock;
    }

    @Override
    public CallVO call(CartAccess access, CallReq request) {
        boolean urge = "URGE".equals(request.kind());
        if (urge && (request.batchNo() == null || request.batchNo().isBlank())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var seat = tables.customerAccess(access);
        // 没坐在桌边的（自提）没有人可叫
        if (seat.tableNo() == null) throw BizException.of(ErrorCode.CONFLICT);
        return DataScopeContext.executeWithoutScope(() -> {
            if (urge && !ownBatch(seat, request.batchNo())) throw BizException.of(ErrorCode.NOT_FOUND);
            return write.execute(tx -> accept(seat, request, urge ? request.batchNo() : null));
        });
    }

    private CallVO accept(TableAccessVO seat, CallReq request, String batchNo) {
        sessions.selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                .eq(FnbGuestSession::getEntityNo, seat.entityNo())
                .eq(FnbGuestSession::getStoreNo, seat.storeNo())
                .eq(FnbGuestSession::getTableNo, seat.tableNo())
                .isNull(FnbGuestSession::getRevokedAt)
                .orderByAsc(FnbGuestSession::getId)
                .last("LIMIT 1 FOR UPDATE"));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var last = actions.selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, seat.entityNo())
                .eq(FnbOperationReceipt::getStoreNo, seat.storeNo())
                .eq(FnbOperationReceipt::getObjectType, OBJECT)
                .eq(FnbOperationReceipt::getObjectNo, seat.tableNo())
                .eq(FnbOperationReceipt::getAction, "CALL_" + request.kind())
                .orderByDesc(FnbOperationReceipt::getId)
                .last("LIMIT 1"));
        if (last != null) {
            var at = Instant.parse(last.getResultHash());
            if (at.plus(REPEAT).isAfter(now)) return new CallVO(last.getOperationNo(), at);
        }
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        var row = new FnbOperationReceipt();
        row.setEntityNo(seat.entityNo());
        row.setStoreNo(seat.storeNo());
        row.setOperationNo(BizKey.next("FCAL"));
        row.setObjectType(OBJECT);
        row.setObjectNo(seat.tableNo());
        row.setAction("CALL_" + request.kind());
        row.setOperatorNo(seat.sessionNo());
        row.setRequestNo(row.getOperationNo());
        row.setReason(note);
        row.setRequestHash(batchNo);
        row.setResultHash(now.toString());
        actions.insert(row);
        publisher.publish(new FoodCustomerCalled(seat.entityNo(), seat.storeNo(), seat.checkNo(), seat.tableNo(),
                        seat.sessionNo(), row.getOperationNo(), batchNo, note, request.kind()),
                new PublishOptions("FOOD:CALL:" + row.getOperationNo(), 1));
        return new CallVO(row.getOperationNo(), now);
    }

    /** 开了单的看批次挂在哪张预点单；先付的没有预点单，看是不是这张桌还在用餐的批次，上一桌客人的不算。 */
    private boolean ownBatch(TableAccessVO seat, String batchNo) {
        var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, seat.entityNo())
                .eq(FnbOrderBatch::getStoreNo, seat.storeNo())
                .eq(FnbOrderBatch::getBatchNo, batchNo)
                .eq(FnbOrderBatch::getStatus, "ACCEPTED"));
        if (batch == null) return false;
        if (batch.getCheckNo() != null) return batch.getCheckNo().equals(seat.checkNo());
        return prepaid.dining(seat.entityNo(), seat.storeNo(), seat.tableNo()).stream()
                .anyMatch(row -> batchNo.equals(row.getBatchNo()));
    }
}
