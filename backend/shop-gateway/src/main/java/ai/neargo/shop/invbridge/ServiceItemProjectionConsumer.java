package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.ItemSpec;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.invbridge.port.NewSkuStock;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;
import java.util.function.Consumer;

/**
 * 远程形态的商品投影（TDD-进销存独立服务与多业态 §2.24 AC-51）：SKU 新建或变更时，在独立服务上建 / 更新物料
 * （{@code PUT /api/inventory/v1/items/by-ref/{skuNo}}），不再走内嵌的 {@link InventoryItemProjectionConsumer}。
 * 商品或分类改成记库存（{@code SKU_INV_MODE_CHANGED}）同样建物料（§2.27 AC-62）。
 *
 * <ul>
 *   <li>名称 = 商品标题 + 规格（服务的物料只有一个名称字段）；条码、商家编码、规格放进 {@code attributes}；</li>
 *   <li>{@code invManaged=false}（不记库存）：空则归档、有数不动；改成不记库存则归档；SKU 删除退役；上下架改在售标记（§2.28）；</li>
 *   <li>新 SKU 带了初始库存：建好物料后设进去（TDD-新商家库存开账与商品补投 §2.4）；</li>
 *   <li>业主没开：当场开账、补投这家之前漏掉的商品，再做这一条（TDD-新商家库存开账与商品补投 §2.2）；</li>
 *   <li>不是写入方：重投也不会好，记警告跳过；</li>
 *   <li>服务不可用：抛出，由发件箱重投。</li>
 * </ul>
 * 幂等：服务端按物料引用 upsert，命令键用事件号，重投同一事件回放同一结果。
 */
@Component
@ConditionalOnInventoryService
public class ServiceItemProjectionConsumer implements OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(ServiceItemProjectionConsumer.class);

    private static final String SKU_UPSERTED = "SKU_UPSERTED";
    /** 商品 / 分类改成记库存（§2.27 AC-62）：载荷字段与 SKU_UPSERTED 同名，只是开关叫 managed */
    private static final String SKU_INV_MODE_CHANGED = "SKU_INV_MODE_CHANGED";
    /** §2.28：SKU 删除、商品上下架 */
    private static final String SKU_RETIRED = "SKU_RETIRED";
    private static final String GOODS_ON_SALE_CHANGED = "GOODS_ON_SALE_CHANGED";
    /** 重投也不会成功的错误：落一行日志放过，不堵住同组后面的事件 */
    private static final Set<InventoryError> SKIP = Set.of(InventoryError.NOT_FOUND, InventoryError.NOT_WRITER,
            InventoryError.CAPABILITY_DISABLED, InventoryError.BAD_REQUEST,
            // 已建物料改计量单位 / 跟踪方式：服务拒绝，要人工处理
            InventoryError.CONFLICT);

    private final InventoryClient client;
    private final InventoryLedgers ledgers;
    private final ObjectMapper json;
    private final ObjectProvider<NewSkuStock> newSkuStock;

    public ServiceItemProjectionConsumer(InventoryClient client, InventoryLedgers ledgers, ObjectMapper json,
                                         ObjectProvider<NewSkuStock> newSkuStock) {
        this.client = client;
        this.ledgers = ledgers;
        this.json = json;
        this.newSkuStock = newSkuStock;
    }

    @Override
    public String handlerId() { return "inventory-item-projection-svc"; }

    /** 与内嵌那条同组：同一 SKU 的建档与下架不乱序（ADR-067） */
    @Override
    public String subscriptionGroup() { return InventoryProductEvents.SUBSCRIPTION_GROUP; }

    @Override
    public boolean supports(String eventType) {
        return SKU_UPSERTED.equals(eventType) || SKU_INV_MODE_CHANGED.equals(eventType)
                || SKU_RETIRED.equals(eventType) || GOODS_ON_SALE_CHANGED.equals(eventType);
    }

    /** 与内嵌四个消费者同一套分派（§2.24 AC-51、§2.27、§2.28） */
    @Override
    public void consume(SysOutbox event) {
        JsonNode p = json.readTree(event.getPayload());
        String type = event.getEventType();
        String entityNo = text(p, "entityNo");
        if (entityNo == null) {
            log.warn("[inv-projection-svc] 载荷缺 entityNo，跳过：{}", event.getAggregateId());
            return;
        }
        if (GOODS_ON_SALE_CHANGED.equals(type)) {
            JsonNode skus = p.get("skuNos");
            JsonNode onSale = p.get("onSale");
            if (skus == null || !skus.isArray() || onSale == null || onSale.isNull()) {
                log.warn("[inv-projection-svc] 上下架载荷不全，跳过：{}", event.getAggregateId());
                return;
            }
            String action = onSale.asBoolean() ? "ON_SALE" : "OFF_SALE";
            for (JsonNode sku : skus) {
                if (sku != null && !sku.isNull()) {
                    String key = "onsale:" + event.getEventNo() + ":" + sku.asString();
                    send(entityNo, sku.asString(), s -> s.itemState(key, sku.asString(), action, null));
                }
            }
            return;
        }
        String skuNo = text(p, "skuNo");
        if (skuNo == null) {
            log.warn("[inv-projection-svc] 载荷缺 skuNo，跳过：{}", event.getAggregateId());
            return;
        }
        if (SKU_RETIRED.equals(type)) {
            // 接位者只在「恰好一条」时才认：多规格矩阵判不出谁顶谁，记个猜的比不记更坏
            JsonNode replaced = p.get("replacedBy");
            String succeededBy = replaced != null && replaced.isArray() && replaced.size() == 1
                    ? replaced.get(0).asString() : null;
            send(entityNo, skuNo, s -> s.itemState("retire:" + event.getEventNo(), skuNo, "RETIRE", succeededBy));
            return;
        }
        boolean modeChange = SKU_INV_MODE_CHANGED.equals(type);
        JsonNode managed = p.get(modeChange ? "managed" : "invManaged");
        if (managed != null && !managed.isNull() && !managed.asBoolean()) {
            // 改成不记：归档（商城已过两道判）；保存时就不记：空则归档、有数不动
            String action = modeChange ? "DEACTIVATE" : "ARCHIVE_IF_EMPTY";
            send(entityNo, skuNo, s -> s.itemState((modeChange ? "sku-mode:" : "sku-upsert:") + event.getEventNo(),
                    skuNo, action, null));
            return;
        }
        boolean projected = send(entityNo, skuNo, s -> {
            s.upsertItem((modeChange ? "sku-mode:" : "sku-upsert:") + event.getEventNo(), skuNo, spec(p));
            if (modeChange) {
                // upsert 不改状态：之前改成不记被归档的，拨回 ACTIVE
                s.itemState("sku-mode-on:" + event.getEventNo(), skuNo, "ACTIVATE", null);
            }
        });
        int initial = p.path("initialStock").asInt(0);
        if (projected && initial > 0) {
            newSkuStock.ifAvailable(stock -> stock.seed(entityNo, skuNo, text(p, "initialStoreNo"), initial));
        }
    }

    /** 没有账本就开完再做一次；不可恢复的错误记警告放过（不堵同组后面的事件），服务不可用抛出由发件箱重投。做成了返回 true */
    private boolean send(String entityNo, String skuNo, Consumer<InventoryClient.Session> call) {
        InventoryClient.Session session = client.owner(entityNo, null, "SYSTEM");
        InventoryException failed = attempt(session, call);
        if (failed != null && ledgerMissing(failed) && openLedger(entityNo)) {
            failed = attempt(session, call);
        }
        if (failed == null) {
            return true;
        }
        if (!SKIP.contains(failed.error())) {
            throw failed;
        }
        log.warn("[inv-projection-svc] {} / {} 未投影：{}", entityNo, skuNo, failed.error().key());
        return false;
    }

    /** 做成了返回 null */
    private static InventoryException attempt(InventoryClient.Session session,
                                              Consumer<InventoryClient.Session> call) {
        try {
            call.accept(session);
            return null;
        } catch (InventoryException e) {
            return e;
        }
    }

    /** 「没有账本」与「没有物料」是同一个错误码，靠参数分 */
    private static boolean ledgerMissing(InventoryException e) {
        return e.error() == InventoryError.NOT_FOUND && e.args().length > 0 && "owner".equals(e.args()[0]);
    }

    /** 开不成就抛出，整条事件由发件箱重投。账本刚开出来时，之前被放过的商品一起补投 */
    private boolean openLedger(String entityNo) {
        var opened = ledgers.open(entityNo);
        if (opened.created()) {
            int goods = ledgers.republishMissing(entityNo);
            log.info("[inv-projection-svc] 给 {} 开了库存账，补投 {} 个商品", entityNo, goods);
        }
        return opened.known();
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
