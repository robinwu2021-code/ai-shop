package ai.neargo.inventory.domain.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 宿主的运营与报表事实（TDD-进销存独立服务与多业态 §2.33）：报表按门店、按时间区间的流水与当前余额；
 * 单本账的概况；本系统全部账本的健康扫描。语义与内嵌 {@code InventoryReportFactsPortAdapter}、
 * {@code MerchantStockDigestServiceImpl}、{@code InventoryHealthServiceImpl} 相同，宿主只做翻译。
 */
public interface HostOpsFactsService {

    /**
     * 门店出货库位（共用货源落到货源仓）在 {@code [from, to)} 的流水，{@code current} 为真时另带当前余额。
     * 门店没有库位时 {@code locationId} 为空、两个列表为空；行数超过 {@code limit} 时 {@code truncated}。
     */
    ReportFacts reportFacts(String ownerId, String storeRef, LocalDateTime from, LocalDateTime to,
                            boolean current, int limit);

    /** 单本账概况：物料数、低于安全库存、滞销、累计流水笔数与最近一笔、开着的盘点单 */
    Digest digest(String ownerId);

    /**
     * 本系统全部账本里该处理的余额：NEGATIVE 负库存 · ZERO_ON_SALE 零库存仍在售 · RETIRED_WITH_STOCK 来源已退休但还有数
     * · STALE 长期未动销。{@code kind} 为空或 ALL 时四类都要；最多 {@code limit} 行。
     */
    List<HealthRow> health(String systemCode, String kind, int limit);

    record LedgerRow(long id, String itemId, String docNo, String docKind, LocalDateTime occurredAt,
                     BigDecimal qtyDelta, BigDecimal balanceAfter) {
    }

    record BalanceRow(String itemId, BigDecimal onHand, BigDecimal reserved, Long version) {
    }

    /** @param baseUom 流水与余额里出现的每件物料的基本单位（物料没有单位时值为空） */
    record ReportFacts(String ownerId, String locationId, List<LedgerRow> ledger, List<BalanceRow> balances,
                       Map<String, String> baseUom, boolean truncated) {
    }

    record Digest(String ownerId, int itemCount, int shortageCount, int staleCount, long ledgerCount,
                  LocalDateTime lastLedgerAt, String openCountNo) {
    }

    record HealthRow(String kind, String ownerType, String ownerRef, String itemId, String itemRef, String name,
                     String specText, int onHand, int reserved, int available, Integer idleDays) {
    }
}
