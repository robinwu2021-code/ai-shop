package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.svc.client.ServiceCallException;
import tools.jackson.databind.ObjectMapper;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.util.List;

/**
 * 打印一侧收事件（TDD-餐饮点餐事件与旁路 P2a、P2b）：受理一批 → 按工位冻结出品单；后付结帐付清 → 冻结结帐单；
 * 后厨退菜、催菜一条任务 → 退菜单、催菜单；换台 → 各工位的换台单。
 *
 * <p>和厨显、桌面同步一样放在接请求的进程：嵌入部署直接调本进程的冻结服务；独立部署在网关侧，经内部接口让餐饮服务冻结。
 * 与出品同时收到受理事件时出品单可能还没建好，交回发件箱稍后重试；冻结按来源去重，重复投递不会多出一张。
 */
public class FoodPrintConsumer implements OutboxHandler {
    public static final String HANDLER = "food-print-v1";
    private static final String ACCEPTED = "DINING_ORDER_ACCEPTED";
    private static final String SERVICE = "DINING_SERVICE_EVENT";
    private static final String CHECK = "FOOD_CHECK_CHANGED";

    private final FoodPrintService prints;
    private final ObjectMapper json;

    public FoodPrintConsumer(FoodPrintService prints, ObjectMapper json) {
        this.prints = prints;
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
                || CHECK.equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        try {
            if (ACCEPTED.equals(event.eventType())) {
                var accepted = json.readValue(event.payload(), DiningOrderAccepted.class);
                if (!prints.freezeKitchen(accepted.entityNo(), accepted.storeNo(), accepted.batchNo()))
                    throw new RetryableOutboxException("Kitchen ticket not ready for printing");
            } else if (DiningSettlementChanged.TYPE.equals(event.eventType())) {
                var changed = json.readValue(event.payload(), DiningSettlementChanged.class);
                if ("SETTLED".equals(changed.action()))
                    prints.freezeCheckout(changed.entityNo(), changed.storeNo(), changed.settlementNo());
            } else if (SERVICE.equals(event.eventType())) {
                var service = json.readValue(event.payload(), DiningServiceEvent.class);
                if ("VOID".equals(service.action()) || "URGE".equals(service.action()))
                    prints.freezeTaskEvent(service.entityNo(), service.storeNo(), service.eventNo(), service.taskNo(),
                            service.action(), service.qty(), service.reason());
            } else if (CHECK.equals(event.eventType())) {
                var changed = json.readValue(event.payload(), CheckChanged.class);
                if ("TRANSFER".equals(changed.action()))
                    prints.freezeTransfer(changed.entityNo(), changed.storeNo(), changed.checkNo(),
                            changed.operationNo(), tables(changed.before()), tables(changed.after()));
            }
        } catch (ServiceCallException failure) {
            // 独立部署时餐饮服务暂时不通：冻结按来源去重，重放安全
            var retry = new RetryableOutboxException("Food print service unavailable");
            retry.initCause(failure);
            throw retry;
        }
        return DeliveryResult.sent();
    }

    private static List<String> tables(CheckVO check) {
        return check == null || check.tableNos() == null ? List.of() : check.tableNos();
    }
}
