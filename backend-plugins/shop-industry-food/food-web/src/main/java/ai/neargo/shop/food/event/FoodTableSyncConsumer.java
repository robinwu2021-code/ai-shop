package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.DiningOrderChanged;
import ai.neargo.shop.food.spi.DiningOrderPlaced;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.food.spi.FoodCartChanged;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import ai.neargo.shop.food.spi.FoodSalesRestrictionChanged;
import ai.neargo.shop.food.spi.FoodSessionChanged;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）：事件 → 受影响的预点单或桌 → 发桌面刷新信号，顾客与 POS 的推送连接各自认领。
 * 沽清、限量变化不属于哪张桌，发整店的菜单信号。
 *
 * <p>只发信号、不写库，也从不交回重试：信号丢了，连接每 30 秒的兜底刷新会补上；为一个提示让发件箱反复投递不划算。
 * 出品进度事件只带批次，要查一次批次拿预点单；查不到（自取、外送，或餐饮核心暂时不通）就不发。
 */
public class FoodTableSyncConsumer implements OutboxHandler {
    private static final Logger log = LoggerFactory.getLogger(FoodTableSyncConsumer.class);
    static final Set<String> TYPES = Set.of(
            "FOOD_CHECK_CHANGED",
            "DINING_ORDER_CHANGED",
            "DINING_ORDER_ACCEPTED",
            "DINING_SERVICE_EVENT",
            DiningSettlementChanged.TYPE,
            FoodCartChanged.TYPE,
            FoodSessionChanged.TYPE,
            DiningOrderPlaced.TYPE,
            FoodPrepayTableMoved.TYPE,
            FoodSalesRestrictionChanged.TYPE);

    private final FoodDeviceRefresh refresh;
    private final FoodTableViewService views;
    private final ObjectMapper json;

    public FoodTableSyncConsumer(FoodDeviceRefresh refresh, FoodTableViewService views, ObjectMapper json) {
        this.refresh = refresh;
        this.views = views;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return FoodOutboxRouting.TABLE_SYNC_HANDLER;
    }

    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return TYPES.contains(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        if (!supports(event.eventType())) throw new IllegalArgumentException("Unexpected table sync event");
        try {
            var signal = signal(event.eventType(), event.payload());
            if (signal != null && (FoodDeviceRefresh.MENU.equals(signal.kind()) || !signal.refs().isEmpty()))
                refresh.signal(signal);
        } catch (RuntimeException failure) {
            log.debug("[food] 桌面刷新信号没发出（靠连接的兜底刷新补）：{} {}", event.eventType(), failure.toString());
        }
        return DeliveryResult.sent();
    }

    /** 事件换成信号；拿不到预点单或桌时为空。 */
    FoodDeviceRefresh.Signal signal(String type, String payload) {
        return switch (type) {
            case "FOOD_CHECK_CHANGED" -> {
                var e = json.readValue(payload, CheckChanged.class);
                yield table(e.entityNo(), e.storeNo(), e.checkNo(), null);
            }
            case "DINING_ORDER_CHANGED" -> {
                var e = json.readValue(payload, DiningOrderChanged.class);
                yield table(e.entityNo(), e.storeNo(), e.checkNo(),
                        e.checkNo() == null ? views.tableOfBatch(e.entityNo(), e.batchNo()) : null);
            }
            case "DINING_ORDER_ACCEPTED" -> {
                var e = json.readValue(payload, DiningOrderAccepted.class);
                // 先付堂食没有预点单：按批次冻结的桌号刷新
                yield table(e.entityNo(), e.storeNo(), e.checkNo(),
                        e.checkNo() == null ? views.tableOfBatch(e.entityNo(), e.batchNo()) : null);
            }
            case "DINING_SERVICE_EVENT" -> {
                var e = json.readValue(payload, DiningServiceEvent.class);
                String check = views.checkOfBatch(e.entityNo(), e.batchNo());
                yield table(e.entityNo(), e.storeNo(), check,
                        check == null ? views.tableOfBatch(e.entityNo(), e.batchNo()) : null);
            }
            case DiningSettlementChanged.TYPE -> {
                var e = json.readValue(payload, DiningSettlementChanged.class);
                // 先付堂食的结帐单没有预点单：按批次冻结的桌号刷新
                yield table(e.entityNo(), e.storeNo(), e.checkNo(),
                        e.checkNo() == null && e.batchNo() != null ? views.tableOfBatch(e.entityNo(), e.batchNo()) : null);
            }
            case FoodCartChanged.TYPE -> {
                var e = json.readValue(payload, FoodCartChanged.class);
                yield table(e.entityNo(), e.storeNo(), e.checkNo(), e.tableNo());
            }
            case FoodSessionChanged.TYPE -> {
                var e = json.readValue(payload, FoodSessionChanged.class);
                yield session(table(e.entityNo(), e.storeNo(), e.checkNo(), e.tableNo()), e.sessionNo());
            }
            case DiningOrderPlaced.TYPE -> {
                var e = json.readValue(payload, DiningOrderPlaced.class);
                yield table(e.entityNo(), e.storeNo(), null, e.tableNo());
            }
            case FoodPrepayTableMoved.TYPE -> {
                var e = json.readValue(payload, FoodPrepayTableMoved.class);
                yield FoodDeviceRefresh.Signal.table(e.entityNo(), e.storeNo(),
                        List.of("TABLE:" + e.fromTableNo(), "TABLE:" + e.toTableNo()));
            }
            case FoodSalesRestrictionChanged.TYPE -> {
                var e = json.readValue(payload, FoodSalesRestrictionChanged.class);
                yield new FoodDeviceRefresh.Signal(e.entityNo(), e.storeNo(), FoodDeviceRefresh.MENU, List.of());
            }
            default -> null;
        };
    }

    /** 入桌变化带上会话号，店员端据此对上待放行的那一位；批量撤销没有会话号。 */
    private static FoodDeviceRefresh.Signal session(FoodDeviceRefresh.Signal signal, String sessionNo) {
        if (signal == null || sessionNo == null) return signal;
        List<String> refs = new ArrayList<>(signal.refs());
        refs.add("SESSION:" + sessionNo);
        return FoodDeviceRefresh.Signal.table(signal.entityNo(), signal.storeNo(), refs);
    }

    private static FoodDeviceRefresh.Signal table(String entity, String store, String checkNo, String tableNo) {
        if (entity == null || store == null) return null;
        List<String> refs = new ArrayList<>();
        if (checkNo != null) refs.add("CHECK:" + checkNo);
        if (tableNo != null) refs.add("TABLE:" + tableNo);
        return FoodDeviceRefresh.Signal.table(entity, store, refs);
    }
}
