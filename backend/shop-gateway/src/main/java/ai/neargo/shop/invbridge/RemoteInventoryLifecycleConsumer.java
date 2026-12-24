package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 远程形态 v2 付款分配（TDD-进销存独立服务与多业态 §2.30）：{@code RemoteInventoryStockPort.confirm(lockNo, 2)}
 * 在付款事务里落的 {@code INV_MIRROR_ALLOCATE} 命令，提交后送到服务 {@code /system/reservations/{ref}/allocate-paid}。
 *
 * <p>与内嵌 {@code InventoryMirrorConsumer} 处理同一事件的那一支相同；服务不可用就抛、由发件箱重投 ——
 * 分配按单号幂等，付款回调不因库存服务抖动而失败，没分配上的预留也不会在重投期间被当成未付款回收（发货前还会再补一次）。
 *
 * <p>按需求计划占的行业先付单另走 {@link IndustryDemandPlans}：付清分配、没付关单撤回都在这里送出，可重投。
 */
@Component
@ConditionalOnInventoryService
@ConditionalOnProperty(prefix = "shop.inventory", name = "stock-authority", havingValue = "INVENTORY")
public class RemoteInventoryLifecycleConsumer implements OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(RemoteInventoryLifecycleConsumer.class);
    static final String ACTOR = "SYSTEM:order";

    private final InventoryReservationClient client;
    private final ObjectMapper json;
    private final IndustryDemandPlans plans;

    public RemoteInventoryLifecycleConsumer(InventoryReservationClient client, ObjectMapper json,
            IndustryDemandPlans plans) {
        this.client = client;
        this.json = json;
        this.plans = plans;
    }

    @Override
    public String handlerId() { return "inventory-lifecycle-svc"; }

    @Override
    public boolean supports(String eventType) {
        return InvMirrorEvent.ALLOCATE.equals(eventType) || InvMirrorEvent.RELEASE.equals(eventType);
    }

    @Override
    public void consume(SysOutbox event) {
        String ref = json.readTree(event.getPayload()).path("ref").asString("");
        if (ref.isBlank()) {
            log.warn("库存命令缺 ref，丢弃：type={} eventNo={}", event.getEventType(), event.getEventNo());
            return;
        }
        // 释放命令只有计划单会发（见 RemoteInventoryStockPort.release）
        if (InvMirrorEvent.RELEASE.equals(event.getEventType())) {
            plans.withdraw(ref);
            return;
        }
        if (plans.allocatePaid(ref)) return;
        try {
            client.allocatePaidByRef(ACTOR, ref);
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
    }
}
