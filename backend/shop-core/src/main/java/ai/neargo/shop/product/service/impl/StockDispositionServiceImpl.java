package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.product.policy.StockLockStates;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.policy.ExecutionStockRetentionGuard;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.product.service.StockDispositionService;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort.Confirmation;
import ai.neargo.shop.spi.product.StockDispositionPort.CurrentState;
import ai.neargo.shop.spi.product.StockDispositionPort.Disposition;
import ai.neargo.shop.spi.product.StockDispositionPort.Lookup;
import ai.neargo.shop.spi.product.StockDispositionPort.Original;
import ai.neargo.shop.spi.product.StockDispositionPort.Outcome;
import ai.neargo.shop.spi.product.StockDispositionPort.OwnerLine;
import ai.neargo.shop.spi.product.StockDispositionPort.Reservation;
import ai.neargo.shop.spi.product.StockDispositionPort.ReservationLookup;
import ai.neargo.shop.spi.product.StockDispositionPort.ReservationView;
import ai.neargo.shop.spi.product.StockDispositionPort.ReleaseView;
import ai.neargo.shop.spi.product.StockPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The existing platform stock owner proves complete original rows and tracked successful mutations.
 */
@Service
public class StockDispositionServiceImpl implements StockDispositionService {
    private final StockLockSqlMapper locks;
    private final SkuSqlMapper skus;
    private final StockPortImpl stock;
    private final ObjectMapper json;

    public StockDispositionServiceImpl(
            StockLockSqlMapper locks, SkuSqlMapper skus, StockPortImpl stock, ObjectMapper json) {
        this.locks = locks;
        this.skus = skus;
        this.stock = stock;
        this.json = json;
    }

    private ExecutionStockRetentionGuard retentionGuard;

    @Autowired
    public void setRetentionGuard(ExecutionStockRetentionGuard retentionGuard) {
        this.retentionGuard = retentionGuard;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ReleaseView releaseOriginal(ReservationLookup request) {
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var original = request.original();
                    var rows = locks.lockOriginal(original.orderNo());
                    retentionGuard.checkLocked(rows);
                    String invalid = invalid(original, rows);
                    boolean held =
                            invalid == null
                                    && rows.stream()
                                            .allMatch(
                                                    row ->
                                                            StockLockStates.LOCKED.equals(
                                                                            row.getStatus())
                                                                    && row
                                                                                    .getConfirmationOperationNo()
                                                                            == null);
                    if (held) {
                        stock.release(original.orderNo());
                        rows = locks.lockOriginal(original.orderNo());
                    }
                    boolean released =
                            invalid(original, rows) == null
                                    && rows.stream()
                                            .allMatch(
                                                    row ->
                                                            StockLockStates.RELEASED.equals(
                                                                            row.getStatus())
                                                                    && row
                                                                                    .getConfirmationOperationNo()
                                                                            == null);
                    String outcome =
                            released ? "RELEASED" : rows.isEmpty() ? "UNKNOWN" : "REJECTED";
                    String reason =
                            released ? null : invalid == null ? "STOCK_NOT_RELEASABLE" : invalid;
                    var evidence =
                            disposition(
                                    original,
                                    request.reservationOperationNo(),
                                    rows,
                                    Outcome.REJECTED,
                                    released ? CurrentState.RELEASED : CurrentState.INCONSISTENT,
                                    reason);
                    String hash =
                            StockDispositionContract.hash(
                                    json.writeValueAsString(
                                            Arrays.asList(
                                                    "STOCK_RESERVATION_RELEASE_V1",
                                                    original,
                                                    request.reservationOperationNo(),
                                                    outcome,
                                                    evidence.lines(),
                                                    reason)));
                    return new ReleaseView(
                            original,
                            request.reservationOperationNo(),
                            outcome,
                            evidence.lines(),
                            hash,
                            Instant.now(),
                            reason);
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ReservationView reserveOriginal(Reservation request) {
        var original = request.original();
        if (!List.of("PLATFORM", "DUAL").contains(original.authority())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        DataScopeContext.executeWithoutScope(
                () -> {
                    for (var need : original.needs()) {
                        var sku =
                                skus.selectOne(
                                        Wrappers.<PrdSku>lambdaQuery()
                                                .eq(PrdSku::getTenantNo, original.tenantNo())
                                                .eq(PrdSku::getSkuNo, need.skuNo()));
                        if (sku == null || !original.entityNo().equals(sku.getEntityNo())) {
                            throw BizException.of(ErrorCode.NOT_FOUND);
                        }
                    }
                });
        stock.lock(
                original.orderNo(),
                original.needs().stream()
                        .map(
                                need ->
                                        new StockPort.SkuQty(
                                                need.skuNo(),
                                                need.quantity(),
                                                need.sourceStoreNo(),
                                                need.fulfillmentRef(),
                                                original.lifecycleVersion()))
                        .toList());
        return observeReservation(
                new ReservationLookup(original, request.reservationOperationNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ReservationView observeReservation(ReservationLookup request) {
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var original = request.original();
                    var rows = locks.lockOriginal(original.orderNo());
                    String invalid = invalid(original, rows);
                    boolean held =
                            invalid == null
                                    && rows.stream()
                                            .allMatch(
                                                    row ->
                                                            StockLockStates.LOCKED.equals(
                                                                            row.getStatus())
                                                                    && row
                                                                                    .getConfirmationOperationNo()
                                                                            == null);
                    String outcome = held ? "RESERVED" : rows.isEmpty() ? "UNKNOWN" : "REJECTED";
                    String reason = held ? null : invalid == null ? "STOCK_NOT_HELD" : invalid;
                    var evidence =
                            disposition(
                                    original,
                                    request.reservationOperationNo(),
                                    rows,
                                    held
                                            ? Outcome.PENDING
                                            : rows.isEmpty() ? Outcome.UNKNOWN : Outcome.REJECTED,
                                    held
                                            ? CurrentState.RESERVED
                                            : rows.isEmpty()
                                                    ? CurrentState.MISSING
                                                    : CurrentState.INCONSISTENT,
                                    reason);
                    String hash =
                            StockDispositionContract.hash(
                                    json.writeValueAsString(
                                            Arrays.asList(
                                                    "STOCK_RESERVATION_V1",
                                                    original,
                                                    request.reservationOperationNo(),
                                                    outcome,
                                                    evidence.lines(),
                                                    reason)));
                    return new ReservationView(
                            original,
                            request.reservationOperationNo(),
                            outcome,
                            evidence.lines(),
                            hash,
                            Instant.now(),
                            reason);
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public Disposition confirmOriginal(Confirmation command) {
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var original = command.original();
                    var rows = locks.lockOriginal(original.orderNo());
                    retentionGuard.checkLocked(rows);
                    String invalid = invalid(original, rows);
                    if (invalid != null) {
                        return disposition(
                                original,
                                command.operationNo(),
                                rows,
                                Outcome.REJECTED,
                                rows.isEmpty() ? CurrentState.MISSING : CurrentState.INCONSISTENT,
                                invalid);
                    }
                    for (var row : rows) {
                        if (row.getConfirmationOperationNo() == null) {
                            if (!StockLockStates.LOCKED.equals(row.getStatus())) {
                                return disposition(
                                        original,
                                        command.operationNo(),
                                        rows,
                                        Outcome.REJECTED,
                                        state(row),
                                        "UNTRACKED_COMPLETED_ORIGINAL");
                            }
                        } else if (!command.operationNo()
                                .equals(row.getConfirmationOperationNo())) {
                            return disposition(
                                    original,
                                    command.operationNo(),
                                    rows,
                                    Outcome.REJECTED,
                                    CurrentState.INCONSISTENT,
                                    "STOCK_OPERATION_CONFLICT");
                        }
                    }
                    for (var row : rows) {
                        if (row.getConfirmationOperationNo() == null) {
                            row.setConfirmationOperationNo(command.operationNo());
                            changed(locks.updateById(row));
                        }
                    }
                    stock.confirm(original.orderNo(), original.lifecycleVersion());
                    return observeLocked(original, command.operationNo());
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public Disposition observeOriginal(Lookup query) {
        return DataScopeContext.executeWithoutScope(
                () -> observeLocked(query.original(), query.operationNo()));
    }

    private Disposition observeLocked(Original original, String operation) {
        var rows = locks.lockOriginal(original.orderNo());
        String invalid = invalid(original, rows);
        if (invalid != null) {
            return disposition(
                    original,
                    operation,
                    rows,
                    Outcome.REJECTED,
                    rows.isEmpty() ? CurrentState.MISSING : CurrentState.INCONSISTENT,
                    invalid);
        }
        if (rows.stream().anyMatch(row -> StockLockStates.RELEASED.equals(row.getStatus()))) {
            return disposition(
                    original,
                    operation,
                    rows,
                    Outcome.REJECTED,
                    CurrentState.RELEASED,
                    "STOCK_RELEASED");
        }
        boolean consumed =
                rows.stream().allMatch(row -> StockLockStates.CONFIRMED.equals(row.getStatus()));
        boolean allocated =
                original.lifecycleVersion() == 2
                        && rows.stream()
                                .allMatch(row -> StockLockStates.ALLOCATED.equals(row.getStatus()));
        boolean marked =
                rows.stream().allMatch(row -> operation.equals(row.getConfirmationOperationNo()));
        if (marked && (consumed || allocated)) {
            return disposition(
                    original,
                    operation,
                    rows,
                    Outcome.APPLIED,
                    consumed ? CurrentState.CONSUMED : CurrentState.ALLOCATED,
                    null);
        }
        if (rows.stream()
                .allMatch(
                        row ->
                                StockLockStates.LOCKED.equals(row.getStatus())
                                        && (row.getConfirmationOperationNo() == null
                                                || operation.equals(
                                                        row.getConfirmationOperationNo())))) {
            return disposition(
                    original,
                    operation,
                    rows,
                    Outcome.PENDING,
                    CurrentState.RESERVED,
                    "STOCK_RESERVED");
        }
        return disposition(
                original,
                operation,
                rows,
                Outcome.REJECTED,
                CurrentState.INCONSISTENT,
                "STOCK_STATE_CONFLICT");
    }

    private String invalid(Original original, List<PrdStockLock> rows) {
        if (!List.of("PLATFORM", "DUAL").contains(original.authority()) || rows.isEmpty()) {
            return "STOCK_ORIGINAL_MISSING";
        }
        var actual = new ArrayList<StockPort.SkuQty>();
        for (var row : rows) {
            if (!original.tenantNo().equals(row.getTenantNo())
                    || !original.manifestHash().equals(row.getSourceManifestHash())
                    || !Objects.equals(original.lifecycleVersion(), row.getLifecycleVersion())
                    || row.getQty() == null
                    || row.getQty() <= 0
                    || row.getFulfillmentRef() == null) {
                return "STOCK_MANIFEST_CONFLICT";
            }
            var identities = skus.lockSkuCurrent(row.getSkuNo());
            if (identities.isEmpty() || identities.stream().anyMatch(sku ->
                    !Integer.valueOf(0).equals(sku.getDeleted()) || !original.tenantNo().equals(sku.getTenantNo())
                    || !original.entityNo().equals(sku.getEntityNo()))) return "STOCK_OWNER_CONFLICT";
            actual.add(
                    new StockPort.SkuQty(
                            row.getSkuNo(),
                            row.getQty(),
                            row.getSourceStoreNo(),
                            row.getFulfillmentRef(),
                            row.getLifecycleVersion()));
        }
        return StockDispositionContract.manifestHash(StockDispositionContract.needs(actual))
                        .equals(original.manifestHash())
                ? null
                : "STOCK_MANIFEST_COVERAGE";
    }

    private Disposition disposition(
            Original original,
            String operation,
            List<PrdStockLock> rows,
            Outcome outcome,
            CurrentState current,
            String reason) {
        var lines =
                rows.stream()
                        .map(
                                row -> {
                                    var state = state(row);
                                    int qty = row.getQty() == null ? 0 : row.getQty();
                                    return new OwnerLine(
                                            Long.toString(row.getId()),
                                            row.getSkuNo(),
                                            row.getSourceStoreNo(),
                                            row.getFulfillmentRef(),
                                            original.entityNo(),
                                            row.getSkuNo(),
                                            row.getStoreNo(),
                                            Integer.valueOf(1).equals(row.getPresale()),
                                            qty,
                                            state == CurrentState.ALLOCATED ? qty : 0,
                                            state == CurrentState.CONSUMED ? qty : 0,
                                            state == CurrentState.RELEASED ? qty : 0,
                                            row.getVersion() == null ? 0 : row.getVersion(),
                                            state);
                                })
                        .toList();
        String hash =
                StockDispositionContract.hash(
                        json.writeValueAsString(
                                Arrays.asList(
                                        "STOCK_DISPOSITION_V1",
                                        original,
                                        operation,
                                        outcome,
                                        current,
                                        lines,
                                        reason)));
        return new Disposition(
                original, operation, outcome, current, lines, hash, Instant.now(), reason);
    }

    private static CurrentState state(PrdStockLock row) {
        return switch (row.getStatus()) {
            case StockLockStates.LOCKED -> CurrentState.RESERVED;
            case StockLockStates.ALLOCATED -> CurrentState.ALLOCATED;
            case StockLockStates.CONFIRMED -> CurrentState.CONSUMED;
            case StockLockStates.RELEASED -> CurrentState.RELEASED;
            default -> CurrentState.INCONSISTENT;
        };
    }

    private static void changed(int affected) {
        if (affected != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
