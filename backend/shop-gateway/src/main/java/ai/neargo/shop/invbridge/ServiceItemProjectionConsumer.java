package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.ItemSpec;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryRemote;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

/**
 * 远程形态的商品投影（TDD-进销存独立服务与多业态 §2.24 AC-51）：SKU 新建或变更时，在独立服务上建 / 更新物料
 * （{@code PUT /api/inventory/v1/items/by-ref/{skuNo}}），不再走内嵌的 {@link InventoryItemProjectionConsumer}。
 * 商品或分类改成记库存（{@code SKU_INV_MODE_CHANGED}）同样建物料（§2.27 AC-62）。
 *
 * <ul>
 *   <li>名称 = 商品标题 + 规格（服务的物料只有一个名称字段）；条码、商家编码、规格放进 {@code attributes}；</li>
 *   <li>{@code invManaged=false}（不记库存、空则退役）服务还没有接口：记警告跳过；</li>
 *   <li>业主没开 / 不是写入方：重投也不会好，记警告跳过 —— 开业主见 deploy/ume/inventory-svc-shop 的 runbook；</li>
 *   <li>服务不可用：抛出，由发件箱重投。</li>
 * </ul>
 * 幂等：服务端按物料引用 upsert，命令键用事件号，重投同一事件回放同一结果。
 */
@Component
@ConditionalOnInventoryRemote
public class ServiceItemProjectionConsumer implements OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(ServiceItemProjectionConsumer.class);

    private static final String SKU_UPSERTED = "SKU_UPSERTED";
    /** 商品 / 分类改成记库存（§2.27 AC-62）：载荷字段与 SKU_UPSERTED 同名，只是开关叫 managed */
    private static final String SKU_INV_MODE_CHANGED = "SKU_INV_MODE_CHANGED";
    /** 重投也不会成功的错误：落一行日志放过，不堵住同组后面的事件 */
    private static final Set<InventoryError> SKIP = Set.of(InventoryError.NOT_FOUND, InventoryError.NOT_WRITER,
            InventoryError.CAPABILITY_DISABLED, InventoryError.BAD_REQUEST,
            // 已建物料改计量单位 / 跟踪方式：服务拒绝，要人工处理
            InventoryError.CONFLICT);

    private final InventoryClient client;
    private final ObjectMapper json;

    public ServiceItemProjectionConsumer(InventoryClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override
    public String handlerId() { return "inventory-item-projection-svc"; }

    /** 与内嵌那条同组：同一 SKU 的建档与下架不乱序（ADR-067） */
    @Override
    public String subscriptionGroup() { return InventoryProductEvents.SUBSCRIPTION_GROUP; }

    @Override
    public boolean supports(String eventType) {
        return SKU_UPSERTED.equals(eventType) || SKU_INV_MODE_CHANGED.equals(eventType);
    }

    @Override
    public void consume(SysOutbox event) {
        JsonNode p = json.readTree(event.getPayload());
        String entityNo = text(p, "entityNo");
        String skuNo = text(p, "skuNo");
        if (entityNo == null || skuNo == null) {
            log.warn("[inv-projection-svc] 载荷缺 entityNo/skuNo，跳过：{}", event.getAggregateId());
            return;
        }
        boolean modeChange = SKU_INV_MODE_CHANGED.equals(event.getEventType());
        JsonNode managed = p.get(modeChange ? "managed" : "invManaged");
        if (managed != null && !managed.isNull() && !managed.asBoolean()) {
            log.warn("[inv-projection-svc] {} / {} 不记库存：服务暂无退役接口，跳过", entityNo, skuNo);
            return;
        }
        try {
            client.owner(entityNo, null, "SYSTEM")
                    .upsertItem((modeChange ? "sku-mode:" : "sku-upsert:") + event.getId(), skuNo, spec(p));
        } catch (InventoryException e) {
            if (!SKIP.contains(e.error())) {
                throw e;
            }
            log.warn("[inv-projection-svc] {} / {} 未投影：{}", entityNo, skuNo, e.error().key());
        }
    }

    ItemSpec spec(JsonNode p) {
        String title = text(p, "title");
        String specText = text(p, "specText");
        String name = specText == null ? title : title == null ? specText : title + " · " + specText;
        ObjectNode attrs = json.createObjectNode();
        putIfPresent(attrs, "specText", specText);
        putIfPresent(attrs, "barcode", text(p, "barcode"));
        putIfPresent(attrs, "merchantSkuCode", text(p, "merchantSkuCode"));
        return new ItemSpec(name, text(p, "saleUnit"), "QUANTITY", null, null,
                attrs.isEmpty() ? null : attrs.toString());
    }

    private static void putIfPresent(ObjectNode n, String k, String v) {
        if (v != null) n.put(k, v);
    }

    private static String text(JsonNode p, String field) {
        JsonNode n = p.get(field);
        // 空串当没有：规格为空的单规格商品，名称不该带个「 · 」尾巴
        return n == null || n.isNull() || n.asString().isBlank() ? null : n.asString();
    }
}
