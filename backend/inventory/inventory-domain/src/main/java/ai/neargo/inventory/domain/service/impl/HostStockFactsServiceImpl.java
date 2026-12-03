package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.entity.InvLedger;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.LedgerMapper;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.HostStockFactsService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@ConditionalOnInventory
@Service
public class HostStockFactsServiceImpl implements HostStockFactsService {

    private final HostReferenceService refs;
    private final ItemMapper items;
    private final BalanceMapper balances;
    private final LedgerMapper ledger;

    public HostStockFactsServiceImpl(HostReferenceService refs, ItemMapper items, BalanceMapper balances,
                                     LedgerMapper ledger) {
        this.refs = refs;
        this.items = items;
        this.balances = balances;
        this.ledger = ledger;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<StockAtRow> stockAt(String ownerId, String storeRef, Collection<String> itemRefs) {
        Map<String, String> itemOfRef = new LinkedHashMap<>();
        for (String ref : new LinkedHashSet<>(itemRefs)) {
            String id = refs.itemIdOf(ownerId, ref);
            if (id != null) {
                itemOfRef.put(ref, id);
            }
        }
        if (itemOfRef.isEmpty()) {
            return List.of();
        }
        // 与内嵌 stockLocationOf 同一兜底：门店没有库位按默认库位，只读路径上不建
        String location = storeRef == null || storeRef.isBlank() ? null : refs.stockLocationOf(ownerId, storeRef);
        if (location == null) {
            location = refs.stockLocationOf(ownerId, null);
        }
        Map<String, InvItem> itemById = new HashMap<>();
        items.selectList(Wrappers.<InvItem>lambdaQuery().eq(InvItem::getOwnerId, ownerId)
                .in(InvItem::getItemId, itemOfRef.values())).forEach(i -> itemById.put(i.getItemId(), i));
        Map<String, InvStockBalance> balanceOf = new HashMap<>();
        if (location != null) {
            balances.selectList(Wrappers.<InvStockBalance>lambdaQuery().eq(InvStockBalance::getOwnerId, ownerId)
                    .eq(InvStockBalance::getLocationId, location).in(InvStockBalance::getItemId, itemOfRef.values()))
                    .forEach(b -> balanceOf.put(b.getItemId(), b));
        }
        List<StockAtRow> out = new ArrayList<>();
        itemOfRef.forEach((ref, id) -> {
            InvItem item = itemById.get(id);
            int safety = item == null || item.getSafetyStock() == null ? 0 : item.getSafetyStock();
            InvStockBalance b = balanceOf.get(id);
            if (b == null) {
                out.add(StockAtRow.of(ref, 0, 0, safety, 0));
            } else if (wholeStock(b)) {
                out.add(StockAtRow.of(ref, b.getOnHand() == null ? 0 : b.getOnHand(),
                        b.getReserved() == null ? 0 : b.getReserved(),
                        b.getSafetyStock() != null ? b.getSafetyStock() : safety,
                        b.getVersion() == null ? 0 : b.getVersion()));
            }
        });
        return out;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<String> touchedItemRefs(String ownerId, String docNo) {
        LinkedHashSet<String> itemIds = new LinkedHashSet<>();
        ledger.selectList(Wrappers.<InvLedger>lambdaQuery().eq(InvLedger::getOwnerId, ownerId)
                .eq(InvLedger::getDocNo, docNo)).forEach(l -> itemIds.add(l.getItemId()));
        if (itemIds.isEmpty()) {
            return List.of();
        }
        Map<String, String> refOf = refs.itemRefsOf(ownerId, itemIds);
        return itemIds.stream().map(refOf::get).filter(r -> r != null).toList();
    }

    /** 非整件余额（称重 / 小数）不给整数口径的线上额度 —— 与内嵌 stockAt 一致 */
    private static boolean wholeStock(InvStockBalance b) {
        try {
            if (b.getOnHandQuantity() != null) b.getOnHandQuantity().intValueExact();
            if (b.getReservedQuantity() != null) b.getReservedQuantity().intValueExact();
            return true;
        } catch (ArithmeticException exactQuantityRequired) {
            return false;
        }
    }
}
