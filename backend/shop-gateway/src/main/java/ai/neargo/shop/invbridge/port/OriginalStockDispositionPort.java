package ai.neargo.shop.invbridge.port;

import ai.neargo.shop.inventory.service.ReservationDispositionService;
import ai.neargo.shop.product.service.StockDispositionService;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.product.StockPort;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/** Frozen authority selects the real original owner, independently of today's primary StockPort. */
@Component
@Primary
public class OriginalStockDispositionPort implements StockDispositionPort {
    private final StockDispositionService platform;
    private final ObjectProvider<ReservationDispositionService> inventory;
    private final ObjectProvider<RemoteInventoryStockPort> inventoryCommands;

    public OriginalStockDispositionPort(
            StockDispositionService platform,
            ObjectProvider<ReservationDispositionService> inventory,
            ObjectProvider<RemoteInventoryStockPort> inventoryCommands) {
        this.platform = platform;
        this.inventory = inventory;
        this.inventoryCommands = inventoryCommands;
    }

    @Override
    public ReservationView reserveOriginal(Reservation request) {
        outside();
        try {
            if ("INVENTORY".equals(request.original().authority())) {
                var adapter = inventoryCommands.getIfAvailable();
                if (adapter == null) {
                    return reservationUnavailable(
                            request.original(), request.reservationOperationNo());
                }
                adapter.lock(
                        request.original().orderNo(),
                        request.original().needs().stream()
                                .map(
                                        need ->
                                                new StockPort.SkuQty(
                                                        need.skuNo(),
                                                        need.quantity(),
                                                        need.sourceStoreNo(),
                                                        need.fulfillmentRef(),
                                                        request.original().lifecycleVersion()))
                                .toList());
            } else if ("DUAL".equals(request.original().authority())) {
                // 双写（DUAL）随内嵌形态退役（TDD-进销存独立服务与多业态 §2.36）：历史 DUAL 原单不再双写，回「暂不可用」
                return reservationUnavailable(request.original(), request.reservationOperationNo());
            } else {
                platform.reserveOriginal(request);
            }
            return observeReservation(
                    new ReservationLookup(request.original(), request.reservationOperationNo()));
        } catch (RuntimeException unavailable) {
            return observeReservation(
                    new ReservationLookup(request.original(), request.reservationOperationNo()));
        }
    }

    @Override
    public ReleaseView releaseOriginal(ReservationLookup request) {
        outside();
        try {
            if ("INVENTORY".equals(request.original().authority())) {
                var owner = inventory.getIfAvailable();
                return owner == null ? releaseUnavailable(request) : owner.releaseOriginal(request);
            }
            if ("DUAL".equals(request.original().authority())) {
                return releaseUnavailable(request);
            }
            return platform.releaseOriginal(request);
        } catch (RuntimeException unavailable) {
            return releaseUnavailable(request);
        }
    }

    private ReleaseView releaseUnavailable(ReservationLookup request) {
        return new ReleaseView(
                request.original(),
                request.reservationOperationNo(),
                "UNKNOWN",
                List.of(),
                StockDispositionContract.hash(
                        "STOCK_RESERVATION_RELEASE_V1:UNAVAILABLE:"
                                + request.reservationOperationNo()),
                Instant.now(),
                "STOCK_OWNER_UNAVAILABLE");
    }

    @Override
    public ReservationView observeReservation(ReservationLookup request) {
        outside();
        try {
            if ("INVENTORY".equals(request.original().authority())) {
                var owner = inventory.getIfAvailable();
                return owner == null
                        ? reservationUnavailable(
                                request.original(), request.reservationOperationNo())
                        : owner.observeReservation(request);
            }
            return platform.observeReservation(request);
        } catch (RuntimeException unavailable) {
            return reservationUnavailable(request.original(), request.reservationOperationNo());
        }
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("counter stock IO requires released Core roots");
        }
    }

    private ReservationView reservationUnavailable(Original original, String operation) {
        return new ReservationView(
                original,
                operation,
                "UNKNOWN",
                List.of(),
                StockDispositionContract.hash("STOCK_RESERVATION_UNAVAILABLE" + operation),
                Instant.now(),
                "STOCK_OWNER_UNAVAILABLE");
    }

    @Override
    public Disposition confirmOriginal(Confirmation command) {
        try {
            var result = confirmOwner(command);
            if ("INVENTORY".equals(command.original().authority())
                    && command.original().lifecycleVersion() == 2
                    && result.outcome() == Outcome.PENDING) {
                var adapter = inventoryCommands.getIfAvailable();
                if (adapter == null) {
                    return unavailable(command.original(), command.operationNo());
                }
                adapter.confirm(command.original().orderNo(), 2);
            }
            // The command-return/queue result is discarded; read the actual committed owner again.
            return observeOwner(new Lookup(command.original(), command.operationNo()));
        } catch (RuntimeException unavailable) {
            return unavailable(command.original(), command.operationNo());
        }
    }

    @Override
    public Disposition observeOriginal(Lookup query) {
        try {
            return observeOwner(query);
        } catch (RuntimeException unavailable) {
            return unavailable(query.original(), query.operationNo());
        }
    }

    private Disposition confirmOwner(Confirmation command) {
        if ("INVENTORY".equals(command.original().authority())) {
            var owner = inventory.getIfAvailable();
            return owner == null
                    ? unavailable(command.original(), command.operationNo())
                    : owner.confirmOriginal(command);
        }
        return platform.confirmOriginal(command);
    }

    private Disposition observeOwner(Lookup query) {
        if ("INVENTORY".equals(query.original().authority())) {
            var owner = inventory.getIfAvailable();
            return owner == null
                    ? unavailable(query.original(), query.operationNo())
                    : owner.observeOriginal(query);
        }
        return platform.observeOriginal(query);
    }

    private Disposition unavailable(Original original, String operation) {
        return new Disposition(
                original,
                operation,
                Outcome.UNKNOWN,
                CurrentState.MISSING,
                List.of(),
                StockDispositionContract.hash("UNAVAILABLE" + operation),
                Instant.now(),
                "STOCK_OWNER_UNAVAILABLE");
    }
}
