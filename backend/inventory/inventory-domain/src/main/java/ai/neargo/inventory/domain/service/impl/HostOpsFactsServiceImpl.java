package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.api.console.InventoryVOs.BalanceVO;
import ai.neargo.inventory.api.console.InventoryVOs.SummaryVO;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.entity.InvLedger;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.LedgerMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.service.HostOpsFactsService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.StockQueryService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@ConditionalOnInventory
@Service
public class HostOpsFactsServiceImpl implements HostOpsFactsService {

    /** 一本账一次最多取多少条余额：扫描上限在行数上，这里只防单账本爆量（同内嵌健康扫描） */
    private static final int PER_OWNER_MAX = 2000;

    private final HostReferenceService refs;
    private final OwnerMapper owners;
    private final ItemMapper items;
    private final BalanceMapper balances;
    private final LedgerMapper ledger;
    private final StockQueryService query;

    public HostOpsFactsServiceImpl(HostReferenceService refs, OwnerMapper owners, ItemMapper items,
                                   BalanceMapper balances, LedgerMapper ledger, StockQueryService query) {
        this.refs = refs;
        this.owners = owners;
        this.items = items;
        this.balances = balances;
        this.ledger = ledger;
        this.query = query;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public ReportFacts reportFacts(String ownerId, String storeRef, LocalDateTime from, LocalDateTime to,
                                   boolean current, int limit) {
        String location = refs.stockLocationOf(ownerId, storeRef);
        if (location == null) {
            return new ReportFacts(ownerId, null, List.of(), current ? List.of() : null, Map.of(), false);
        }
        // 发生日口径：balanceAfter 按过账顺序，补录的单证明不了日界，所以只给区间内的流水本身
        List<LedgerRow> rows = ledger.selectList(Wrappers.<InvLedger>lambdaQuery().eq(InvLedger::getOwnerId, ownerId)
                        .eq(InvLedger::getLocationId, location).ge(InvLedger::getOccurredAt, from)
                        .lt(InvLedger::getOccurredAt, to)
                        .orderByAsc(InvLedger::getOccurredAt).orderByAsc(InvLedger::getId).last("LIMIT " + (limit + 1)))
                .stream().map(l -> new LedgerRow(l.getId(), l.getItemId(), l.getDocNo(), l.getDocKind(),
                        l.getOccurredAt(), l.getQtyDeltaQuantity(), l.getBalanceAfterQuantity())).toList();
        boolean truncated = rows.size() > limit;
        List<BalanceRow> now = null;
        if (current && !truncated) {
            now = balances.selectList(Wrappers.<InvStockBalance>lambdaQuery().eq(InvStockBalance::getOwnerId, ownerId)
                            .eq(InvStockBalance::getLocationId, location).orderByAsc(InvStockBalance::getItemId)
                            .last("LIMIT " + (limit - rows.size() + 1)))
                    .stream().map(b -> new BalanceRow(b.getItemId(), b.getOnHandQuantity(), b.getReservedQuantity(),
                            b.getVersion())).toList();
            truncated = rows.size() + now.size() > limit;
        }
        Map<String, String> uom = new LinkedHashMap<>();
        rows.forEach(r -> uom.put(r.itemId(), null));
        if (now != null) {
            now.forEach(b -> uom.put(b.itemId(), null));
        }
        if (!uom.isEmpty()) {
            items.selectList(Wrappers.<InvItem>lambdaQuery().eq(InvItem::getOwnerId, ownerId)
                    .in(InvItem::getItemId, uom.keySet())).forEach(i -> uom.put(i.getItemId(), i.getBaseUom()));
        }
        return new ReportFacts(ownerId, location, rows, now, uom, truncated);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public Digest digest(String ownerId) {
        SummaryVO s = query.summary(ownerId, null);
        List<Map<String, Object>> agg = ledger.selectMaps(Wrappers.<InvLedger>query()
                .select("COUNT(*) AS c", "MAX(occurred_at) AS last_at").eq("owner_id", ownerId));
        Map<String, Object> row = agg.isEmpty() || agg.get(0) == null ? Map.of() : lower(agg.get(0));
        return new Digest(ownerId, s.itemCount(), s.shortageCount(), s.staleCount(),
                row.get("c") instanceof Number n ? n.longValue() : 0L, time(row.get("last_at")), s.openCountNo());
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<HealthRow> health(String systemCode, String kind, int limit) {
        boolean all = kind == null || kind.isBlank() || "ALL".equals(kind);
        List<HealthRow> out = new ArrayList<>();
        for (InvOwner owner : owners.selectList(Wrappers.<InvOwner>lambdaQuery().eq(InvOwner::getSystemCode, systemCode)
                .isNotNull(InvOwner::getExternalRef).orderByAsc(InvOwner::getOwnerId))) {
            if (out.size() >= limit) {
                break;
            }
            List<BalanceVO> rows = query.balances(owner.getOwnerId(), null, "all", PER_OWNER_MAX);
            if (rows.isEmpty()) {
                continue;
            }
            Map<String, Integer> onSale = new HashMap<>();
            items.selectList(Wrappers.<InvItem>lambdaQuery().eq(InvItem::getOwnerId, owner.getOwnerId())
                            .in(InvItem::getItemId, rows.stream().map(BalanceVO::itemId).toList()))
                    .forEach(i -> onSale.put(i.getItemId(), i.getSourceOnSale()));
            Map<String, String> refOf = refs.itemRefsOf(owner.getOwnerId(), rows.stream().map(BalanceVO::itemId).toList());
            for (BalanceVO b : rows) {
                if (out.size() >= limit) {
                    break;
                }
                String k = classify(b, onSale.get(b.itemId()));
                if (k == null || (!all && !k.equals(kind))) {
                    continue;
                }
                out.add(new HealthRow(k, owner.getExternalType(), owner.getExternalRef(), b.itemId(),
                        refOf.get(b.itemId()), b.name(), b.specText(), b.onHand(), b.reserved(), b.available(),
                        "STALE".equals(k) && b.lastMovedAt() != null
                                ? (int) Duration.between(b.lastMovedAt(), LocalDateTime.now()).toDays() : null));
            }
        }
        return out;
    }

    /**
     * 顺序即优先级（同内嵌）：负数压过零库存在售。「在售」只认来源在售标记为 1 —— 空值是还没同步过，不当成在售。
     */
    private static String classify(BalanceVO b, Integer sourceOnSale) {
        if (b.available() < 0) {
            return "NEGATIVE";
        }
        if (b.available() == 0 && sourceOnSale != null && sourceOnSale == 1) {
            return "ZERO_ON_SALE";
        }
        if (b.flags() != null && b.flags().contains("RETIRED")) {
            return "RETIRED_WITH_STOCK";
        }
        if (b.flags() != null && b.flags().contains("STALE")) {
            return "STALE";
        }
        return null;
    }

    private static Map<String, Object> lower(Map<String, Object> row) {
        Map<String, Object> out = new HashMap<>();
        row.forEach((k, v) -> out.put(k.toLowerCase(), v));
        return out;
    }

    private static LocalDateTime time(Object o) {
        return o instanceof LocalDateTime t ? t : o instanceof java.sql.Timestamp ts ? ts.toLocalDateTime() : null;
    }
}
