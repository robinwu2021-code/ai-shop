package ai.neargo.inventory.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PatchExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.annotation.PutExchange;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 库存服务宿主接口的声明式描述（TDD §2.23）：主数据、单据、调拨、成对单据、出库池、查询、事件、命令。
 * 电商（系统凭证 + 账本头）与 ShareHub（账本凭证，账本头留空）用同一份；直接用 {@link InventoryClient}。
 *
 * <p>每个方法的前四个头：账本编号、账本类型（系统凭证时用，账本凭证留空）、幂等键（写操作）、操作人。
 * 单据详情等结构多变的响应用 {@link JsonNode}，其余是与服务端同名字段的记录。
 */
@HttpExchange("/api/inventory/v1")
public interface InventoryHostApi {

    String OWNER_REF = "X-Inventory-Owner-Ref";
    String OWNER_TYPE = "X-Inventory-Owner-Type";
    String IDEMPOTENCY_KEY = "Idempotency-Key";
    String ACTOR = "X-Inventory-Actor";

    // ── 主数据 ────────────────────────────────────────────────────────────

    @PutExchange("/items/by-ref/{ref}")
    Upserted upsertItem(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(IDEMPOTENCY_KEY) String key,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @PathVariable("ref") String ref, @RequestBody ItemSpec spec);

    /** 在售 / 退役 / 启停 / 空则归档（TDD-进销存独立服务与多业态 §2.28） */
    @PostExchange("/items/by-ref/{ref}/state")
    ItemState itemState(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(IDEMPOTENCY_KEY) String key,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @PathVariable("ref") String ref, @RequestBody ItemStateReq req);

    @PutExchange("/external-targets/{type}/{ref}")
    JsonNode syncTarget(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(IDEMPOTENCY_KEY) String key,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @PathVariable("type") String type, @PathVariable("ref") String ref,
                        @RequestBody TargetSync sync);

    @GetExchange("/external-targets")
    List<JsonNode> targets(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                           @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                           @RequestParam(value = "type", required = false) String type,
                           @RequestParam(value = "parentRef", required = false) String parentRef);

    @GetExchange("/warehouses")
    List<Warehouse> warehouses(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                               @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                               @RequestParam(value = "holderRef", required = false) String holderRef);

    @PostExchange("/warehouses")
    Created createWarehouse(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                            @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                            @RequestHeader(IDEMPOTENCY_KEY) String key,
                            @RequestHeader(value = ACTOR, required = false) String actor,
                            @RequestBody WarehouseCreate body);

    // ── 入库 ──────────────────────────────────────────────────────────────

    @PostExchange("/inbounds")
    DocNo createInbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(IDEMPOTENCY_KEY) String key,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @RequestBody InboundCreate body);

    @PostExchange("/inbounds/{no}/post")
    DocNo postInbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                      @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                      @RequestHeader(IDEMPOTENCY_KEY) String key,
                      @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no);

    @PostExchange("/inbounds/{no}/cancel")
    DocNo cancelInbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(IDEMPOTENCY_KEY) String key,
                        @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no);

    @PostExchange("/inbounds/{no}/receive")
    Receipt receive(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                    @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                    @RequestHeader(IDEMPOTENCY_KEY) String key,
                    @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no,
                    @RequestBody Receive body);

    @GetExchange("/inbounds/{no}")
    JsonNode inbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                     @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                     @PathVariable("no") String no);

    // ── 出库 ──────────────────────────────────────────────────────────────

    @PostExchange("/outbounds")
    DocNo createOutbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestHeader(IDEMPOTENCY_KEY) String key,
                         @RequestHeader(value = ACTOR, required = false) String actor,
                         @RequestBody OutboundCreate body);

    @PatchExchange("/outbounds/{no}")
    DocNo appendOutbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestHeader(IDEMPOTENCY_KEY) String key,
                         @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no,
                         @RequestBody OutboundAppend body);

    @PostExchange("/outbounds/{no}/post")
    DocNo postOutbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                       @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                       @RequestHeader(IDEMPOTENCY_KEY) String key,
                       @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no);

    @PostExchange("/outbounds/{no}/cancel")
    DocNo cancelOutbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestHeader(IDEMPOTENCY_KEY) String key,
                         @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no);

    @GetExchange("/outbounds/{no}")
    JsonNode outbound(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                      @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                      @PathVariable("no") String no);

    // ── 账内调拨 ──────────────────────────────────────────────────────────

    @PostExchange("/transfers")
    DocNo createTransfer(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestHeader(IDEMPOTENCY_KEY) String key,
                         @RequestHeader(value = ACTOR, required = false) String actor,
                         @RequestBody TransferCreate body);

    @PostExchange("/transfers/{no}/{action}")
    DocNo transferAction(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestHeader(IDEMPOTENCY_KEY) String key,
                         @RequestHeader(value = ACTOR, required = false) String actor, @PathVariable("no") String no,
                         @PathVariable("action") String action);

    @GetExchange("/transfers/{no}")
    JsonNode transfer(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                      @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                      @PathVariable("no") String no);

    // ── 成对单据 ──────────────────────────────────────────────────────────

    @GetExchange("/paired-transfers")
    List<JsonNode> pairedTransfers(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                                   @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                                   @RequestParam("direction") String direction,
                                   @RequestParam(value = "status", required = false) String status);

    // ── 出库池 ────────────────────────────────────────────────────────────

    @GetExchange("/dispatch-pool")
    List<JsonNode> dispatchPool(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                                @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                                @RequestParam(value = "status", required = false) List<String> status,
                                @RequestParam(value = "rootTargetRef", required = false) List<String> rootTargetRef,
                                @RequestParam(value = "serialNo", required = false) String serialNo);

    @PostExchange("/dispatch-pool/claims")
    Claim claim(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                @RequestHeader(IDEMPOTENCY_KEY) String key,
                @RequestHeader(value = ACTOR, required = false) String actor, @RequestBody ClaimRequest body);

    @PostExchange("/dispatch-pool/{dispatchId}/revoke")
    DocNo revoke(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                 @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                 @RequestHeader(IDEMPOTENCY_KEY) String key,
                 @RequestHeader(value = ACTOR, required = false) String actor,
                 @PathVariable("dispatchId") String dispatchId, @RequestBody Reason body);

    // ── 查询 ──────────────────────────────────────────────────────────────

    @GetExchange("/balances")
    List<Balance> balances(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                           @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                           @RequestParam(value = "itemRef", required = false) String itemRef,
                           @RequestParam(value = "locationRef", required = false) String locationRef);

    /** 按门店问几件货现在多少（§2.29 AC-70） */
    @GetExchange("/stock-at")
    List<StockAtRow> stockAt(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                             @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                             @RequestParam(value = "storeRef", required = false) String storeRef,
                             @RequestParam("itemRefs") List<String> itemRefs);

    // ── 物料目录 / 精确需求计划 / 生产扣料（TDD-进销存独立服务与多业态 §2.32） ────────────
    // 请求体与回执与商城内部接口逐字段相同，宿主自己的记录直接收发，这里不再抄一份

    /** {@code action}：{@code batch}（按物料号）/ {@code by-sku}（按 SKU + 门店） */
    @PostExchange("/materials/{action}")
    JsonNode materials(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                       @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                       @PathVariable("action") String action, @RequestBody Object body);

    /** {@code action}：reserve / withdraw / query / accept-unpaid / allocate-paid / issue-delta / issue / release / supplement / reverse */
    @PostExchange("/demand-plans/{action}")
    JsonNode demandPlan(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @PathVariable("action") String action, @RequestBody Object body);

    /** {@code action}：consume / query / reverse */
    @PostExchange("/production/{action}")
    JsonNode production(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @RequestHeader(value = ACTOR, required = false) String actor,
                        @PathVariable("action") String action, @RequestBody Object body);

    // ── 配方（TDD-进销存独立服务与多业态 §2.34）：体与回执用 JsonNode，宿主自己的记录直接收发 ────────────

    /** 建草稿 {@code {storeNo, skuNo, recipeCode?, yieldQty, yieldUnit, lines, adjustments}} */
    @PostExchange("/recipes")
    JsonNode createRecipe(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                          @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                          @RequestHeader(IDEMPOTENCY_KEY) String key,
                          @RequestHeader(value = ACTOR, required = false) String actor,
                          @RequestBody Object body);

    /** 整体替换草稿定义 {@code {yieldQty, yieldUnit, lines, adjustments}}；已发布 409 */
    @PutExchange("/recipes/{recipeNo}")
    JsonNode replaceRecipe(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                           @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                           @RequestHeader(IDEMPOTENCY_KEY) String key,
                           @RequestHeader(value = ACTOR, required = false) String actor,
                           @PathVariable("recipeNo") String recipeNo, @RequestBody Object body);

    /** 发布 {@code {effectiveFrom?}} */
    @PostExchange("/recipes/{recipeNo}/publish")
    JsonNode publishRecipe(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                           @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                           @RequestHeader(IDEMPOTENCY_KEY) String key,
                           @RequestHeader(value = ACTOR, required = false) String actor,
                           @PathVariable("recipeNo") String recipeNo, @RequestBody Object body);

    /** 按 SKU 取时点生效版本 {@code {storeNo, skuNos, recipeCode?, at?}} */
    @PostExchange("/recipes/effective")
    JsonNode effectiveRecipes(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                              @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                              @RequestBody Object body);

    @GetExchange("/recipes")
    JsonNode recipeHistory(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                           @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                           @RequestParam("storeNo") String storeNo, @RequestParam("skuNo") String skuNo,
                           @RequestParam(value = "recipeCode", required = false) String recipeCode);

    @GetExchange("/recipes/{recipeNo}")
    JsonNode recipe(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                    @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                    @PathVariable("recipeNo") String recipeNo);

    @GetExchange("/serials")
    List<Serial> serials(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                         @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                         @RequestParam(value = "itemRef", required = false) String itemRef,
                         @RequestParam(value = "locationRef", required = false) String locationRef);

    @GetExchange("/in-transit")
    List<InTransit> inTransit(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                              @RequestHeader(value = OWNER_TYPE, required = false) String ownerType);

    @GetExchange("/events")
    JsonNode events(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                    @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                    @RequestParam(value = "afterSeq", required = false) Long afterSeq,
                    @RequestParam(value = "limit", required = false) Integer limit);

    @PostExchange("/event-acks")
    JsonNode ackEvents(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                       @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                       @RequestBody Ack body);

    /** 结果未知时按原幂等键查命令结果 */
    @GetExchange("/commands/{requestId}")
    JsonNode command(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                     @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                     @PathVariable("requestId") String requestId);

    /** 系统级：多账本批量余额（只认系统凭证） */
    @PostExchange("/system/balances/query")
    List<OwnerBalances> balancesAcross(@RequestBody BalancesQuery body);

    /** 一本账上这张单（预留单号）的库存轨迹（TDD-进销存独立服务与多业态 §2.31）；结构多变，用 {@link JsonNode} */
    @GetExchange("/reservations/{ref}/trace")
    JsonNode orderTrace(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                        @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                        @PathVariable("ref") String ref);

    /** 系统级：本系统所有账本上这张单的库存轨迹 */
    @GetExchange("/system/reservations/{ref}/trace")
    JsonNode orderTraceAcross(@PathVariable("ref") String ref);

    /** 系统级：校验第三方开放接口凭证，回它属于本系统的哪本账（凭证在请求体里） */
    @PostExchange("/system/open-credentials/verify")
    OpenCredentialOwner verifyOpenCredential(@RequestBody OpenCredentialCheck body);

    /** 系统级：按凭证号吊销开放接口凭证（只吊本系统账本的） */
    @PostExchange("/system/open-credentials/{credentialId}/revoke")
    JsonNode revokeOpenCredential(@PathVariable("credentialId") String credentialId);

    // ── 美业执行留存（§2.33） ───────────────────────────────────────────

    /** 只读观察：原单事实（或结构冲突原因）与本组件已有的留存头、链接 */
    @PostExchange("/execution-retentions/observe")
    JsonNode retentionObserve(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                              @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                              @RequestBody RetentionExpect body);

    @PostExchange("/execution-retentions/retain")
    JsonNode retentionRetain(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                             @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                             @RequestHeader(IDEMPOTENCY_KEY) String key,
                             @RequestHeader(value = ACTOR, required = false) String actor,
                             @RequestBody RetentionRetain body);

    @PostExchange("/execution-retentions/issued")
    JsonNode retentionIssued(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                             @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                             @RequestHeader(IDEMPOTENCY_KEY) String key,
                             @RequestHeader(value = ACTOR, required = false) String actor,
                             @RequestBody RetentionIssued body);

    // ── 报表与运营（§2.33） ─────────────────────────────────────────────

    /** 门店出货库位在 {@code [from, to)} 的流水；区间含此刻时另带当前余额 */
    @GetExchange("/report-facts")
    ReportFacts reportFacts(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                            @RequestHeader(value = OWNER_TYPE, required = false) String ownerType,
                            @RequestParam("storeRef") String storeRef,
                            @RequestParam("from") Instant from, @RequestParam("to") Instant to,
                            @RequestParam("limit") int limit);

    @GetExchange("/digest")
    Digest digest(@RequestHeader(value = OWNER_REF, required = false) String ownerRef,
                  @RequestHeader(value = OWNER_TYPE, required = false) String ownerType);

    /** 系统级：本系统全部账本里该处理的余额（只认系统凭证） */
    @GetExchange("/system/health")
    List<HealthRow> health(@RequestParam(value = "kind", required = false) String kind,
                           @RequestParam("limit") int limit);

    // ── 请求 / 响应 ───────────────────────────────────────────────────────

    record ItemSpec(String name, String baseUom, String trackingMode, String gatePolicy, String gateRefType,
                    String attributes) {
    }

    record Upserted(String itemId) {
    }

    /** @param action ON_SALE / OFF_SALE / ACTIVATE / DEACTIVATE / RETIRE / ARCHIVE_IF_EMPTY */
    record ItemStateReq(String action, String succeededBy) {
    }

    /** 可用 = 实存 − 占用 − 安全库存，不小于 0 */
    record StockAtRow(String itemRef, int onHand, int reserved, int safety, int available, long version) {
    }

    /** {@code found=false}：服务上没有这件物料 */
    record ItemState(boolean found, String itemId, String status) {
    }

    record OwnerRef(String type, String ref) {
    }

    /** @param linkedOwner 对象在同系统里也有账本（兄弟门店、加盟店）时填，发给它的出库一出一入 */
    record TargetSync(String name, String parentRef, String status, Long sourceVersion, OwnerRef linkedOwner,
                      String linkedLocationRef) {
    }

    record WarehouseCreate(String name, String externalRef, String holderRef) {
    }

    record Warehouse(String locationId, String name, String externalRef, String regionRef, String holderRef,
                     String status) {
    }

    record Created(String locationId) {
    }

    record SerialIn(String serialNo, String gateRef, String parentSerialNo) {
    }

    record InLine(String itemId, String itemRef, Integer qty, String gateRef, List<SerialIn> serials) {
    }

    record InboundCreate(String locationId, String locationRef, String purpose, String sourceRef, String basis,
                         List<String> attachmentRefs, String remark, List<InLine> lines) {
    }

    record OutLine(String itemId, String itemRef, Integer qty, String parentSerialNo) {
    }

    record OutboundCreate(String locationId, String locationRef, String purpose, String reasonCode,
                          Map<String, String> targets, String remark, List<OutLine> lines, List<String> serialNos) {
    }

    record OutboundAppend(List<OutLine> lines, List<String> serialNos) {
    }

    record DocNo(String docNo) {
    }

    record Received(String itemId, String itemRef, int qty) {
    }

    record Receive(List<Received> lines) {
    }

    record Receipt(String docNo, String pairNo) {
    }

    record QtyLine(String itemId, String itemRef, int qty) {
    }

    record TransferCreate(String fromLocationId, String fromLocationRef, String toLocationId, String toLocationRef,
                          List<QtyLine> lines, List<String> serialNos, String remark) {
    }

    record ClaimRequest(List<String> dispatchIds, String businessRef) {
    }

    record Claim(String claimNo, List<String> dispatchIds) {
    }

    record Reason(String reason) {
    }

    record Balance(String itemId, String itemRef, String locationId, String locationRef, BigDecimal onHand,
                   BigDecimal reserved, BigDecimal unavailable, BigDecimal available) {
    }

    record Serial(String serialNo, String itemId, String itemRef, String locationId, String locationRef,
                  String parentSerialNo, String episodeId, String gateRef, List<String> holdReasons) {
    }

    record InTransit(String kind, String rootTargetType, String rootTargetRef, String itemId, BigDecimal qty,
                     String docNo) {
    }

    record Ack(long seq) {
    }

    record OwnerKey(String type, String ref) {
    }

    record BalancesQuery(List<OwnerKey> owners, Set<String> itemRefs) {
    }

    record OwnerBalances(String ownerType, String ownerRef, String error, List<Balance> balances) {
    }

    /** {@code toString} 不带密钥 */
    record OpenCredentialCheck(String appKey, String appSecret, String scope) {
        @Override
        public String toString() {
            return "OpenCredentialCheck[appKey=" + appKey + ", scope=" + scope + "]";
        }
    }

    record OpenCredentialOwner(String ownerRef, String ownerType) {
    }

    /** 留存期望：原单号、组件号、账本宿主编号、生命周期版本、是否原生确认、确认号、门店、执行号 */
    record RetentionExpect(String orderRef, String componentNo, String entityRef, int lifecycleVersion,
                           boolean nativeConfirmation, String confirmationOperationNo, String storeRef,
                           String executionNo) {
    }

    /** @param claim 留存头（宿主算好的各列）；@param rowJson 原单行号 → 宿主的原行快照 */
    record RetentionRetain(RetentionExpect expect, String factsDigest, JsonNode claim, Map<Long, String> rowJson) {
    }

    record RetentionIssued(RetentionExpect expect, String factsDigest, String observationJson,
                           String observationHash) {
    }

    record LedgerRow(long id, String itemId, String docNo, String docKind, LocalDateTime occurredAt,
                     BigDecimal qtyDelta, BigDecimal balanceAfter) {
    }

    record BalanceRow(String itemId, BigDecimal onHand, BigDecimal reserved, Long version) {
    }

    /** {@code locationId} 为空 = 门店没有库位；{@code balances} 为空 = 区间不含此刻；{@code truncated} = 超过行数上限 */
    record ReportFacts(String ownerId, String locationId, List<LedgerRow> ledger, List<BalanceRow> balances,
                       Map<String, String> baseUom, boolean truncated) {
    }

    record Digest(String ownerId, int itemCount, int shortageCount, int staleCount, long ledgerCount,
                  LocalDateTime lastLedgerAt, String openCountNo) {
    }

    /** @param kind NEGATIVE / ZERO_ON_SALE / RETIRED_WITH_STOCK / STALE */
    record HealthRow(String kind, String ownerType, String ownerRef, String itemId, String itemRef, String name,
                     String specText, int onHand, int reserved, int available, Integer idleDays) {
    }
}
