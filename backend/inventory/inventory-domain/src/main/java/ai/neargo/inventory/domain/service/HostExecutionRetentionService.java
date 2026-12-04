package ai.neargo.inventory.domain.service;

import ai.neargo.inventory.domain.entity.InvExecutionRetention;
import ai.neargo.inventory.domain.entity.InvExecutionRetentionClaim;

import java.util.List;
import java.util.Map;

/**
 * 美业执行留存的库存一侧（TDD-进销存独立服务与多业态 §2.33 AC-33.1～AC-33.4）：服务执行开始时把这单的预留 / 已出库事实「钉住」，
 * 之后不再被退款回补、退货收货动到。语义照内嵌 {@code ReservationExecutionRetentionServiceImpl} 的库存部分：
 * 锁住原单的预留头与行、核对结构（整单就绪、确认号、行数量、出库与流水、余额仍护得住预留）、写留存头与逐行链接。
 *
 * <p><b>证明里的哈希、执行证据、操作人与镜像都在宿主</b>（它们是宿主的契约类型）：服务按宿主给的期望核对、给出原样事实与
 * 事实摘要；宿主算好留存头的各列再带着摘要来写，锁内摘要变了即冲突，不写。
 */
public interface HostExecutionRetentionService {

    /** 只读观察：当前事实（或结构冲突原因）、本组件已有的留存头与链接 */
    Observation observe(String ownerId, Expect expect);

    /**
     * 锁内重算事实，摘要与 {@code factsDigest} 一致才写；本组件已有留存头时不写、原样回。
     *
     * @param rowJson 每一行原单的宿主快照（原单行号 → JSON），逐行链接照抄
     */
    Observation retain(String ownerId, Expect expect, String factsDigest, InvExecutionRetentionClaim claim,
                       Map<Long, String> rowJson);

    /** 已出库观察：留存头与链接还没记过就记下，记过的必须完全相同 */
    Observation recordIssued(String ownerId, Expect expect, String factsDigest, String observationJson,
                             String observationHash);

    /**
     * @param orderRef                原单号（预留头的 external_ref）
     * @param entityRef               账本宿主编号（须等于本账本）
     * @param nativeConfirmation      true = 原生确认（头上的确认号必须相等）；false = 双写镜像（头上为空或相等）
     * @param storeRef                原单门店（每一行的来源门店须等于它）
     * @param executionNo             执行号：同一预留不得被另一执行号留存过
     */
    record Expect(String orderRef, String componentNo, String entityRef, int lifecycleVersion,
                  boolean nativeConfirmation, String confirmationOperationNo, String storeRef, String executionNo) {
    }

    record Head(String ownerId, String reservationId, String externalRef, int lifecycleVersion,
                String sourceManifestHash, String confirmationOperationNo, long dispositionRevision, String state,
                String outboundNo) {
    }

    record Line(long originalLineId, int lineNo, String ownerId, String reservationId, String itemId,
                String locationId, String sourceSkuNo, String sourceStoreNo, String fulfillmentRef, int originalQty,
                int issuedQty, int releasedQty, String outboundNo) {
    }

    record OutboundLine(long id, int lineNo, String ownerId, String itemId, int quantity, Long unitCostMinor) {
    }

    record Ledger(long id, int lineNo, String ownerId, String itemId, String locationId, String docKind,
                  String docNo, String reasonCode, int quantityDelta, int balanceAfter, Long unitCostMinor) {
    }

    record Outbound(String outboundNo, String ownerId, String locationId, String sourceRef, String reservationId,
                    String state, String purpose, int totalQty, List<OutboundLine> lines, List<Ledger> ledger,
                    List<Ledger> reversals) {
    }

    /** 字段与宿主证明记录同名同序：宿主可直接反序列化成自己的证明类型 */
    record Facts(List<Head> heads, List<Line> lines, List<Outbound> outbounds, String disposition) {
    }

    /**
     * @param installation 留存表的安装状态：INSTALLED / ABSENT / CORRUPT；不是 INSTALLED 时其余为空
     * @param conflict     结构冲突原因（同内嵌的原因码）；有它时 {@code facts} 为空
     */
    record Observation(String installation, String conflict, Facts facts, String factsDigest,
                       InvExecutionRetentionClaim claim, List<InvExecutionRetention> links) {
    }
}
