package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.service.ReservationDispositionService;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort.Confirmation;
import ai.neargo.shop.spi.product.StockDispositionPort.CurrentState;
import ai.neargo.shop.spi.product.StockDispositionPort.Disposition;
import ai.neargo.shop.spi.product.StockDispositionPort.Lookup;
import ai.neargo.shop.spi.product.StockDispositionPort.Original;
import ai.neargo.shop.spi.product.StockDispositionPort.Outcome;
import ai.neargo.shop.spi.product.StockDispositionPort.OwnerLine;
import ai.neargo.shop.spi.product.StockDispositionPort.ReleaseView;
import ai.neargo.shop.spi.product.StockDispositionPort.ReservationLookup;
import ai.neargo.shop.spi.product.StockDispositionPort.ReservationView;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * 远程形态的原单处置（TDD-进销存独立服务与多业态 §2.30）：冻结来源为 INVENTORY 的柜台单 / 服务执行，
 * 由 {@code OriginalStockDispositionPort} 按冻结来源选到这里，经服务 {@code /reservations/originals/{orderNo}/…}。
 *
 * <p>判定在服务（与内嵌 {@code ReservationDispositionServiceImpl} 同一套规则），证据哈希在这里按商城契约拼，
 * 与内嵌逐字同形。业主 = 原单冻结的商家号。服务上本商家没有这张原单（404）= 原单缺失，与内嵌查不到预留头相同；
 * 其余失败原样抛，由 {@code OriginalStockDispositionPort} 记成「库存方不可用」。
 */
@Component
@ConditionalOnInventoryService
public class RemoteReservationDisposition implements ReservationDispositionService {

    static final String ACTOR = "SYSTEM:order";
    private static final String MISSING = "STOCK_ORIGINAL_MISSING";

    private final InventoryReservationClient client;
    private final ObjectMapper json;

    public RemoteReservationDisposition(InventoryReservationClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override
    public ReleaseView releaseOriginal(ReservationLookup request) {
        Original original = request.original();
        InventoryStockApi.Verdict v = call(() -> client.releaseOriginal(original.entityNo(), ACTOR,
                original.orderNo(), manifest(original)), "UNKNOWN");
        List<OwnerLine> lines = lines(v);
        String hash = hash("STOCK_RESERVATION_RELEASE_V1", original, request.reservationOperationNo(), v.outcome(),
                lines, v.reason());
        return new ReleaseView(original, request.reservationOperationNo(), v.outcome(), lines, hash, Instant.now(),
                v.reason());
    }

    @Override
    public ReservationView observeReservation(ReservationLookup request) {
        Original original = request.original();
        InventoryStockApi.Verdict v = call(() -> client.holdCheck(original.entityNo(), original.orderNo(),
                manifest(original)), "UNKNOWN");
        List<OwnerLine> lines = lines(v);
        String hash = hash("STOCK_RESERVATION_V1", original, request.reservationOperationNo(), v.outcome(), lines,
                v.reason());
        return new ReservationView(original, request.reservationOperationNo(), v.outcome(), lines, hash,
                Instant.now(), v.reason());
    }

    @Override
    public Disposition confirmOriginal(Confirmation command) {
        Original original = command.original();
        return disposition(original, command.operationNo(), call(() -> client.confirmOriginal(original.entityNo(),
                ACTOR, original.orderNo(), operation(original, command.operationNo())), "REJECTED"));
    }

    @Override
    public Disposition observeOriginal(Lookup query) {
        Original original = query.original();
        return disposition(original, query.operationNo(), call(() -> client.disposition(original.entityNo(),
                original.orderNo(), operation(original, query.operationNo())), "REJECTED"));
    }

    private Disposition disposition(Original original, String operation, InventoryStockApi.Verdict v) {
        Outcome outcome = Outcome.valueOf(v.outcome());
        CurrentState state = CurrentState.valueOf(v.state());
        List<OwnerLine> lines = lines(v);
        String hash = hash("STOCK_DISPOSITION_V1", original, operation, outcome, state, lines, v.reason());
        return new Disposition(original, operation, outcome, state, lines, hash, Instant.now(), v.reason());
    }

    /** 本商家没有这张原单（404）→ 与内嵌「预留头为空」同一结局：missingOutcome + MISSING，没有行 */
    private static InventoryStockApi.Verdict call(java.util.function.Supplier<InventoryStockApi.Verdict> call,
                                                  String missingOutcome) {
        try {
            return call.get();
        } catch (InventoryException e) {
            if (e.error() == InventoryError.NOT_FOUND) {
                return new InventoryStockApi.Verdict(missingOutcome, CurrentState.MISSING.name(), MISSING, List.of());
            }
            throw e;
        }
    }

    private static InventoryStockApi.Manifest manifest(Original original) {
        return new InventoryStockApi.Manifest(original.lifecycleVersion(), original.manifestHash());
    }

    private static InventoryStockApi.Operation operation(Original original, String operationNo) {
        return new InventoryStockApi.Operation(manifest(original), operationNo);
    }

    private static List<OwnerLine> lines(InventoryStockApi.Verdict v) {
        return v.lines() == null ? List.of() : v.lines().stream().map(l -> new OwnerLine(l.ownerRowNo(), l.skuNo(),
                l.sourceStoreNo(), l.fulfillmentRef(), l.ownerNo(), l.itemNo(), l.locationNo(), null,
                l.originalQuantity(), l.allocatedQuantity(), l.consumedQuantity(), l.releasedQuantity(), l.revision(),
                CurrentState.valueOf(l.state()))).toList();
    }

    /** 与内嵌同一拼法：{@code [版本, 原单, 操作号, 结局, (状态,) 行, 原因]} 的 JSON 再 SHA-256 */
    private String hash(Object... parts) {
        return StockDispositionContract.hash(json.writeValueAsString(Arrays.asList(parts)));
    }
}
