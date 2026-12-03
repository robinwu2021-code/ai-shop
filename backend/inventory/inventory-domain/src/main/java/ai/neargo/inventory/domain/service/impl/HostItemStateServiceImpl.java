package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.service.HostItemStateService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.support.InvEnums.MasterStatus;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@ConditionalOnInventory
@Service
public class HostItemStateServiceImpl implements HostItemStateService {

    private final HostReferenceService refs;
    private final ItemMapper items;
    private final BalanceMapper balances;

    public HostItemStateServiceImpl(HostReferenceService refs, ItemMapper items, BalanceMapper balances) {
        this.refs = refs;
        this.items = items;
        this.balances = balances;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Result apply(String ownerId, String itemRef, Action action, String succeededBy) {
        String itemId = refs.itemIdOf(ownerId, itemRef);
        InvItem item = itemId == null ? null : items.selectOne(Wrappers.<InvItem>lambdaQuery()
                .eq(InvItem::getOwnerId, ownerId).eq(InvItem::getItemId, itemId).last("FOR UPDATE"));
        if (item == null) {
            return Result.NOT_FOUND;
        }
        switch (action) {
            case ON_SALE, OFF_SALE -> item.setSourceOnSale(action == Action.ON_SALE ? 1 : 0);
            case ACTIVATE -> item.setStatus(MasterStatus.ACTIVE);
            // 商城改成不记库存前已过「有数要店主确认」两道判，这里照内嵌 setItemActive(false) 直接归档
            case DEACTIVATE -> item.setStatus(MasterStatus.ARCHIVED);
            case RETIRE -> {
                // 退休时间只盖一次（重投不漂）；接位者不管归不归档都记下；有数的留在 ACTIVE 等人处置
                if (item.getRetiredAt() == null) {
                    item.setRetiredAt(LocalDateTime.now());
                }
                item.setSucceededBy(succeededBy);
                if (empty(ownerId, itemId)) {
                    item.setStatus(MasterStatus.ARCHIVED);
                }
            }
            case ARCHIVE_IF_EMPTY -> {
                if (!MasterStatus.ARCHIVED.equals(item.getStatus()) && empty(ownerId, itemId)) {
                    item.setStatus(MasterStatus.ARCHIVED);
                }
            }
        }
        items.updateById(item);
        return new Result(true, itemId, item.getStatus());
    }

    /** 任一库位有在库或预留就不算空（合计为 0 不行：+5 / -5 正是最该有人看的账；预留着的货归档后扣不到） */
    private boolean empty(String ownerId, String itemId) {
        return !balances.exists(Wrappers.<InvStockBalance>lambdaQuery()
                .eq(InvStockBalance::getOwnerId, ownerId).eq(InvStockBalance::getItemId, itemId)
                .and(w -> w.ne(InvStockBalance::getOnHandQuantity, 0).or().ne(InvStockBalance::getReservedQuantity, 0)));
    }
}
