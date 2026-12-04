package ai.neargo.inventory.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.Map;

/**
 * 库存服务 · 商城传统下单路径要用的其余接口（M8）：系统级按单号的动作（不带业主头）、
 * 按商家的退货回补 / 部分释放 / 商品页改库存。
 */
@HttpExchange("/api/inventory/v1")
public interface InventoryStockApi {

    @PostExchange("/system/reservations/{ref}/release")
    Map<String, String> releaseByRef(@RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                     @PathVariable("ref") String ref);

    @PostExchange("/system/reservations/{ref}/commit")
    Map<String, String> commitByRef(@RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                    @PathVariable("ref") String ref);

    @PostExchange("/system/reservations/{ref}/allocate-paid")
    Map<String, String> allocatePaidByRef(@RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                          @PathVariable("ref") String ref);

    @PostExchange("/system/fulfillments/{fulfillmentRef}/issue")
    Map<String, String> issueByFulfillment(@RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                           @PathVariable("fulfillmentRef") String fulfillmentRef);

    @PostExchange("/system/fulfillments/{fulfillmentRef}/release-allocated")
    Map<String, String> releaseAllocatedByFulfillment(@RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                                      @PathVariable("fulfillmentRef") String fulfillmentRef);

    @PostExchange("/reservations/{ref}/release-allocated-to")
    InventoryReservationApi.View releaseAllocatedTo(
            @RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
            @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
            @RequestHeader(InventoryReservationApi.ACTOR) String actor,
            @PathVariable("ref") String ref, @RequestBody ReleaseTo body);

    @PostExchange("/reservations/restores")
    Restored restore(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                     @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
                     @RequestHeader(InventoryReservationApi.ACTOR) String actor, @RequestBody Restore body);

    @PostExchange("/stock/on-hand")
    Map<String, Object> setOnHand(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                                  @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
                                  @RequestHeader(InventoryReservationApi.ACTOR) String actor,
                                  @RequestBody OnHand body);

    // ── 原单处置与退货收货（TDD-进销存独立服务与多业态 §2.30） ───────────────────────

    @PostExchange("/reservations/originals/{orderNo}/hold-check")
    Verdict holdCheck(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                      @PathVariable("orderNo") String orderNo, @RequestBody Manifest body);

    @PostExchange("/reservations/originals/{orderNo}/release")
    Verdict releaseOriginal(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                            @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
                            @RequestHeader(InventoryReservationApi.ACTOR) String actor,
                            @PathVariable("orderNo") String orderNo, @RequestBody Manifest body);

    @PostExchange("/reservations/originals/{orderNo}/confirm")
    Verdict confirmOriginal(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                            @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
                            @RequestHeader(InventoryReservationApi.ACTOR) String actor,
                            @PathVariable("orderNo") String orderNo, @RequestBody Operation body);

    @PostExchange("/reservations/originals/{orderNo}/disposition")
    Verdict disposition(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                        @PathVariable("orderNo") String orderNo, @RequestBody Operation body);

    @PostExchange("/return-receipts")
    Receipt receiveReturn(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                          @RequestHeader(InventoryReservationApi.IDEMPOTENCY_KEY) String key,
                          @RequestHeader(InventoryReservationApi.ACTOR) String actor, @RequestBody ReturnReceipt body);

    @GetExchange("/return-receipts/{receiptNo}")
    Receipt returnReceipt(@RequestHeader(InventoryReservationApi.OWNER_REF) String ownerRef,
                          @PathVariable("receiptNo") String receiptNo);

    /** 宿主冻结的原单清单：生命周期版本 + 清单哈希 */
    record Manifest(int lifecycleVersion, String manifestHash) {
    }

    record Operation(Manifest manifest, String operationNo) {
    }

    /**
     * @param outcome 释放 RELEASED / REJECTED / UNKNOWN；预留 RESERVED / …；处置 PENDING / APPLIED / REJECTED / UNKNOWN
     * @param state   RESERVED / ALLOCATED / CONSUMED / RELEASED / EXPIRED / MISSING / INCONSISTENT
     */
    record Verdict(String outcome, String state, String reason, List<VerdictLine> lines) {
    }

    record VerdictLine(String ownerRowNo, String skuNo, String sourceStoreNo, String fulfillmentRef, String ownerNo,
                       String itemNo, String locationNo, int originalQuantity, int allocatedQuantity,
                       int consumedQuantity, int releasedQuantity, long revision, String state) {
    }

    /** @param originalRef 原订单号；行给 SKU 号，品质 SALEABLE / UNSALEABLE */
    record ReturnReceipt(String receiptNo, String afterSaleNo, String originalRef, String fulfillmentRef,
                         List<ReturnLine> lines) {
    }

    record ReturnLine(String itemRef, int qty, String quality) {
    }

    /** @param status COMPLETED / PENDING */
    record Receipt(String receiptNo, String status) {
    }

    record ReleaseTo(String fulfillmentRef, List<Target> targets) {
    }

    record Target(String itemId, String itemRef, int cumulativeQty) {
    }

    /** 按原单回补：{@code originalRef} = 原订单号，行给 SKU 号 / 门店号 / 履约单号 */
    record Restore(String restoreNo, String originalRef, List<InventoryReservationApi.Line> lines) {
    }

    record Restored(String restoreNo, String originalRef) {
    }

    record OnHand(String itemId, String itemRef, String locationId, String locationRef, int onHand, String reason,
                  String source) {
    }
}
