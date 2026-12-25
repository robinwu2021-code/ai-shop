package ai.neargo.shop.food.event;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.svc.client.ServiceCallException;
import tools.jackson.databind.ObjectMapper;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 打印一侧收事件（TDD-餐饮点餐事件与旁路 P2a、P2b）：受理一批 → 按工位冻结出品单；后付结帐付清 → 冻结结帐单；
 * 后厨退菜、催菜、等叫、叫起、重做、报损 → 对应的单；换台、加桌、并帐、拆菜、移批次、先付换桌 → 各工位的单。
 * 出不出纸看门店给每种单设的自动出单策略，没设就不出。
 *
 * <p>和厨显、桌面同步一样放在接请求的进程：嵌入部署直接调本进程的冻结服务；独立部署在网关侧，经内部接口让餐饮服务冻结。
 * 与出品同时收到受理事件时出品单可能还没建好：先请出品一侧把单建完（同一批只会有一张，两边谁先到都一样）再冻结，
 * 不等发件箱重投；建不成才交回重试。冻结按来源去重，重复投递不会多出一张。
 */
public class FoodPrintConsumer implements OutboxHandler {
    public static final String HANDLER = "food-print-v1";
    private static final String ACCEPTED = "DINING_ORDER_ACCEPTED";
    private static final String SERVICE = "DINING_SERVICE_EVENT";
    private static final String CHECK = "FOOD_CHECK_CHANGED";
    /** 要出纸的后厨动作：做给没有屏的档口看。 */
    private static final Set<String> PRINTED = Set.of("VOID", "URGE", "HOLD", "FIRE", "REMAKE", "LOSS");

    private final FoodPrintService prints;
    /** 没有出品服务的进程（只开运营端）给空，出品单没建好就等重投。 */
    private final Supplier<KitchenTaskService> kitchen;
    private final ObjectMapper json;

    public FoodPrintConsumer(FoodPrintService prints, Supplier<KitchenTaskService> kitchen, ObjectMapper json) {
        this.prints = prints;
        this.kitchen = kitchen;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return HANDLER;
    }

    /** 写的是行业库的打印事实，不在发件箱的事务里，靠来源去重保证重放安全。 */
    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return ACCEPTED.equals(type) || DiningSettlementChanged.TYPE.equals(type) || SERVICE.equals(type)
                || CHECK.equals(type) || FoodPrepayTableMoved.TYPE.equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        try {
            if (ACCEPTED.equals(event.eventType())) {
                var accepted = json.readValue(event.payload(), DiningOrderAccepted.class);
                if (!freezeKitchen(accepted) && !(build(accepted, event.eventNo()) && freezeKitchen(accepted)))
                    throw new RetryableOutboxException("Kitchen ticket not ready for printing");
            } else if (DiningSettlementChanged.TYPE.equals(event.eventType())) {
                var changed = json.readValue(event.payload(), DiningSettlementChanged.class);
                if ("SETTLED".equals(changed.action()))
                    prints.freezeCheckout(changed.entityNo(), changed.storeNo(), changed.settlementNo());
            } else if (SERVICE.equals(event.eventType())) {
                var service = json.readValue(event.payload(), DiningServiceEvent.class);
                if (service.fired() != null) {
                    if (!service.fired().isEmpty())
                        prints.freezeFire(service.entityNo(), service.storeNo(), service.eventNo(), service.fired());
                } else if (PRINTED.contains(service.action()))
                    prints.freezeTaskEvent(service.entityNo(), service.storeNo(), service.eventNo(), service.taskNo(),
                            service.action(), service.qty(), service.reason());
            } else if (CHECK.equals(event.eventType())) {
                var changed = json.readValue(event.payload(), CheckChanged.class);
                if ("TRANSFER".equals(changed.action()))
                    prints.freezeTransfer(changed.entityNo(), changed.storeNo(), changed.checkNo(),
                            changed.operationNo(), tables(changed.before()), tables(changed.after()));
                else if ("COMBINE_TABLES".equals(changed.action()))
                    prints.freezeCombine(changed.entityNo(), changed.storeNo(), changed.checkNo(),
                            changed.operationNo(), tables(changed.before()), tables(changed.after()));
                else if (changed.moved() != null)
                    prints.freezeMoved(changed.entityNo(), changed.storeNo(), changed.action(),
                            changed.operationNo(), changed.moved());
            } else if (FoodPrepayTableMoved.TYPE.equals(event.eventType())) {
                var moved = json.readValue(event.payload(), FoodPrepayTableMoved.class);
                prints.freezeBatchTransfer(moved.entityNo(), moved.storeNo(), moved.batchNos(), moved.transferNo(),
                        List.of(moved.fromTableNo()), List.of(moved.toTableNo()));
            }
        } catch (ServiceCallException | BizException failure) {
            // 独立部署时餐饮服务暂时不通，或出品单还建不成：都按来源去重，重放安全
            var retry = new RetryableOutboxException("Food print or kitchen service unavailable");
            retry.initCause(failure);
            throw retry;
        }
        return DeliveryResult.sent();
    }

    /** 把这批的出品单建完；同一批只有一张，出品一侧自己也在建时，后到的那个直接查回。 */
    private boolean build(DiningOrderAccepted accepted, String eventNo) {
        var service = kitchen.get();
        if (service == null) return false;
        service.accepted(accepted.entityNo(), accepted.storeNo(), accepted.batchNo(), eventNo);
        return true;
    }

    private boolean freezeKitchen(DiningOrderAccepted accepted) {
        return prints.freezeKitchen(accepted.entityNo(), accepted.storeNo(), accepted.batchNo());
    }

    private static List<String> tables(CheckVO check) {
        return check == null || check.tableNos() == null ? List.of() : check.tableNos();
    }
}
