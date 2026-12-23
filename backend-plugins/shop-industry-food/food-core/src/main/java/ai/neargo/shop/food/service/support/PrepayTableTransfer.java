package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.support.TableOccupancyOperations.PrepayTransfer;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 先付桌换到空桌（TDD-餐饮先付换桌与完成 §2）：桌台 → 会话 → 购物车 → 批次，一步一个事务、一步只写一个模块的表。
 * 桌台一步做完就算换成；后面几步可以重跑，没做完的由 {@link #recover} 接着做。
 */
public final class PrepayTableTransfer {
    private static final Logger LOG = LoggerFactory.getLogger(PrepayTableTransfer.class);

    private final TableOccupancyOperations tables;
    private final Supplier<DiningSessionService> sessions;
    private final Supplier<CheckCartService> carts;
    private final PrepayDiningBatches dining;
    private final PrepayBatchTables batches;

    public PrepayTableTransfer(TableOccupancyOperations tables, Supplier<DiningSessionService> sessions,
            Supplier<CheckCartService> carts, PrepayDiningBatches dining, PrepayBatchTables batches) {
        this.tables = tables;
        this.sessions = sessions;
        this.carts = carts;
        this.dining = dining;
        this.batches = batches;
    }

    public OperationResultVO transfer(String entity, String store, String actor, TableCommands.PrepayTransfer req,
            String key) {
        if (req.fromTableNo().equals(req.toTableNo())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String hash = FoodCommandFingerprint.hash("transfer-prepay:v1", req.fromTableNo(),
                req.fromVersion().toString(), req.toTableNo(), req.toVersion().toString(), req.reason());
        String operationNo = CommandBusinessKey.derive("FOPR", TableOccupancyOperations.PREPAY_TRANSFER, entity,
                store, actor, key);
        return DataScopeContext.executeWithoutScope(() -> {
            tables.transferPrepay(entity, store, req, operationNo, key, hash, actor, () -> admit(entity, store, req));
            var transfer = tables.findPrepayTransfer(entity, store, operationNo);
            if (!hash.equals(transfer.requestHash())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            boolean done = "APPLIED".equals(transfer.status()) || finished(transfer);
            return new OperationResultVO(new OperationVO(operationNo, done ? "SUCCEEDED" : "RECOVERING", 0L,
                    req.toTableNo()));
        });
    }

    /** 后台补做：桌已换、其余几步没做完的。返回做完了几次。 */
    public int recover(Duration olderThan, int limit) {
        return DataScopeContext.executeWithoutScope(() -> (int) tables
                .stalledPrepayTransfers(RowTimes.local(Instant.now().minus(olderThan)), limit).stream()
                .filter(this::finished).count());
    }

    /**
     * 换桌做完之后才写进来的单（下单时查过原桌还没待清、落库却晚了）还挂在原桌：跟到新桌，新桌又换过就一直跟下去。
     * 原桌清台之前都认得出来。返回移了没有。
     */
    public boolean follow(String entity, String store, String tableNo) {
        var transfer = tables.lastTransferFrom(entity, store, tableNo);
        if (transfer == null || !"APPLIED".equals(transfer.status()) || !moveBatches(transfer)) {
            return false;
        }
        follow(entity, store, transfer.toTableNo());
        return true;
    }

    private void admit(String entity, String store, TableCommands.PrepayTransfer req) {
        if (!dining.unpaid(entity, store, req.fromTableNo()).isEmpty()
                || carts.get().tableCartLines(entity, store, req.fromTableNo(), true) > 0) {
            throw BizException.of(ErrorCode.FOOD_TABLE_PAYING);
        }
        if (carts.get().tableCartLines(entity, store, req.toTableNo(), false) > 0) {
            throw BizException.of(ErrorCode.FOOD_TABLE_TARGET_ORDERING);
        }
    }

    private boolean finished(PrepayTransfer transfer) {
        try {
            finish(transfer);
            return true;
        } catch (RuntimeException later) {
            LOG.warn("FOOD prepay transfer deferred: {} {}", transfer.operationNo(), later.toString());
            return false;
        }
    }

    private void finish(PrepayTransfer transfer) {
        String entity = transfer.entityNo();
        String store = transfer.storeNo();
        String from = transfer.fromTableNo();
        sessions.get().moveUnseatedSessions(entity, store, from, transfer.toTableNo(), transfer.operatorNo(),
                transfer.operationNo());
        carts.get().moveTableCart(entity, store, from, transfer.toTableNo(), transfer.operatorNo());
        var current = transfer;
        do {
            moveBatches(current);
            current = tables.findPrepayTransfer(entity, store, transfer.operationNo());
        } while (!tables.landPrepayTransfer(transfer, () -> dining.attached(entity, store, from).isEmpty()));
    }

    private boolean moveBatches(PrepayTransfer transfer) {
        var left = dining.attached(transfer.entityNo(), transfer.storeNo(), transfer.fromTableNo()).stream()
                .map(batch -> batch.getBatchNo()).toList();
        if (left.isEmpty()) {
            return false;
        }
        tables.recordTransferred(transfer, left);
        batches.move(transfer, left);
        return true;
    }
}
