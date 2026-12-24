package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import ai.neargo.shop.spi.product.StockPort.ReturnLine;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Supplier;

/**
 * 传统下单路径（{@code StockPort}）里已翻到库存服务的那部分商家（ADR-046 M8）。
 * 业主 = 商家号，物料 = SKU 号，库位 = 门店号（空 = 商家默认库位），由服务换号；错误码与内嵌同一套翻译。
 */
class ServiceStockRoute {

    private static final Logger log = LoggerFactory.getLogger(ServiceStockRoute.class);
    static final String ACTOR = "SYSTEM:order";

    private final InventoryReservationClient client;
    private final StoreLocations locations;

    ServiceStockRoute(InventoryReservationClient client, StoreLocations locations) {
        this.client = client;
        this.locations = locations;
    }

    /**
     * 幂等键 = 订单号 + 商家 + 生命周期 + 行（SKU / 门店 / 履约单 / 数量）：回包丢了同键重发由服务回放；
     * 同一单号换了行（赠品不够、只锁付费件再试）是另一条命令，由领域按单号判（同单号同内容幂等）。
     */
    void reserve(String merchant, String lockNo, List<SkuQty> items, long ttlSeconds, int lifecycleVersion) {
        List<InventoryReservationApi.Line> lines = items.stream().map(ServiceStockRoute::line).toList();
        translate(() -> {
            items.forEach(item -> locations.ensure(merchant, item.storeNo(), ACTOR));
            return client.reserve(merchant, ACTOR, key("reserve", lockNo, merchant,
                            String.valueOf(lifecycleVersion), lines.toString()),
                    new InventoryReservationApi.Reserve(lockNo, lines, ttlSeconds, lifecycleVersion));
        });
    }

    void cancel(String merchant, String lockNo) {
        translate(() -> client.cancel(merchant, ACTOR, lockNo));
    }

    /** 补偿用：锁货半途失败时撤回已在服务上占的那几家；撤不掉也有到期回收兜底，只记日志 */
    void cancelQuietly(String merchant, String lockNo) {
        try {
            client.cancel(merchant, ACTOR, lockNo);
        } catch (RuntimeException e) {
            log.warn("锁货失败后的补偿取消没成功，交给到期回收 merchant={} lockNo={} 原因={}", merchant, lockNo,
                    e.getClass().getSimpleName());
        }
    }

    /** 关单 / 取消支付：拿不到明细，按单号释放；服务没回应也不挡关单 —— 预留有到期回收兜底 */
    void releaseByRef(String lockNo) {
        try {
            client.releaseByRef(ACTOR, lockNo);
        } catch (RuntimeException e) {
            log.warn("按单号释放服务侧预留失败，交给到期回收 lockNo={} 原因={}", lockNo, e.getClass().getSimpleName());
        }
    }

    void commitByRef(String lockNo) {
        translate(() -> client.commitByRef(ACTOR, lockNo));
    }

    void allocatePaidByRef(String lockNo) {
        translate(() -> {
            client.allocatePaidByRef(ACTOR, lockNo);
            return null;
        });
    }

    void issue(String fulfillmentRef) {
        translate(() -> client.issueByFulfillment(ACTOR, fulfillmentRef));
    }

    void releaseAllocated(String fulfillmentRef) {
        translate(() -> {
            client.releaseAllocatedByFulfillment(ACTOR, fulfillmentRef);
            return null;
        });
    }

    void releaseAllocatedTo(String merchant, String orderNo, String fulfillmentRef, List<SkuQty> targets) {
        translate(() -> client.releaseAllocatedTo(merchant, ACTOR, orderNo, new InventoryStockApi.ReleaseTo(
                fulfillmentRef, targets.stream()
                .map(t -> new InventoryStockApi.Target(null, t.skuNo(), t.qty())).toList())));
    }

    /** 幂等键 = 售后单号（回补用途号）+ 商家；领域本身也按用途号只回补一次 */
    void restore(String merchant, String restoreNo, String originalRef, List<SkuQty> items) {
        translate(() -> client.restore(merchant, ACTOR, key("restore", restoreNo, merchant),
                new InventoryStockApi.Restore(restoreNo, originalRef,
                        items.stream().map(ServiceStockRoute::line).toList())));
    }

    /** 退货收货（§2.30）：幂等键 = 收货单号 + 商家 */
    void receiveReturn(String merchant, String receiptNo, String afterSaleNo, String originalOrderNo,
                       String fulfillmentRef, List<ReturnLine> lines) {
        translate(() -> client.receiveReturn(merchant, ACTOR, key("return", receiptNo, merchant),
                new InventoryStockApi.ReturnReceipt(receiptNo, afterSaleNo, originalOrderNo, fulfillmentRef,
                        lines.stream().map(l -> new InventoryStockApi.ReturnLine(l.skuNo(), l.qty(),
                                l.quality().name())).toList())));
    }

    String returnReceiptStatus(String merchant, String receiptNo) {
        return translate(() -> client.returnReceipt(merchant, receiptNo)).status();
    }

    void setOnHand(String merchant, String skuNo, String storeNo, int onHand, String reason) {
        translate(() -> {
            locations.ensure(merchant, storeNo, ACTOR);
            client.setOnHand(merchant, ACTOR, new InventoryStockApi.OnHand(null, skuNo, null, storeNo, onHand,
                    reason == null ? "OTHER" : reason, "GOODS_PAGE"));
            return null;
        });
    }

    /**
     * 稳定幂等键：类别 + 自然键的 SHA-256 前 48 位（服务的键列 64 字符，订单号 / 商家号长短不一，拼原文会超长）。
     * 同一自然键永远得到同一个键。
     */
    static String key(String kind, String... parts) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(String.join("|", parts).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return kind + ":" + java.util.HexFormat.of().formatHex(digest).substring(0, 48);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static InventoryReservationApi.Line line(SkuQty q) {
        return new InventoryReservationApi.Line(null, null, q.skuNo(), q.storeNo(), q.qty(), q.fulfillmentRef());
    }

    private static <T> T translate(Supplier<T> call) {
        try {
            return call.get();
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
    }
}
