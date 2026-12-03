package ai.neargo.inventory.domain.service;

/**
 * 宿主按自己的物料号改物料状态（TDD-进销存独立服务与多业态 §2.28）：在售标记、退役、启停、空则归档。
 * 规则与内嵌 {@code InventoryAclService} 的 markItemOnSale / retireItem / setItemActive / retireItemIfEmpty 相同。
 */
public interface HostItemStateService {

    /** 动作：{@code ON_SALE} / {@code OFF_SALE} / {@code ACTIVATE} / {@code DEACTIVATE} / {@code RETIRE} / {@code ARCHIVE_IF_EMPTY} */
    enum Action { ON_SALE, OFF_SALE, ACTIVATE, DEACTIVATE, RETIRE, ARCHIVE_IF_EMPTY }

    /**
     * @param succeededBy 仅 RETIRE：接位的宿主物料号，判不出为空
     * @return 物料不存在时 {@code found=false}（还没投影就被删 / 下架，不是错误）
     */
    Result apply(String ownerId, String itemRef, Action action, String succeededBy);

    record Result(boolean found, String itemId, String status) {
        public static final Result NOT_FOUND = new Result(false, null, null);
    }
}
