package ai.neargo.inventory.domain.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 线下卖出（TDD-进销存独立服务与多业态 §2.26）：柜台卖掉了几件，账上就减几件。
 *
 * <p>一次卖出 = 一张 {@code OFFLINE_SALE} 出库单直接过账；撤销 = 一张 {@code OFFLINE_RETURN} 入库单指回原单号，两张都留着。
 * 不记售价、不挂预留、没有去向。服务经 {@code /console/docs/offline-sales} 暴露；商城内嵌形态另有一份同逻辑
 * （{@code ai.neargo.shop.invbridge.OfflineSaleService}），内嵌退役时删那份。
 */
public interface OfflineSaleDocService {

    /** @param qty 卖出件数，必须为正（撤销走 {@link #revoke}） */
    record SaleLine(String skuNo, int qty) {
    }

    /** 一行卖出记录。{@code revoked} 为真时这一单已被撤销 */
    record SaleRow(String docNo, LocalDateTime occurredAt, int totalQty, boolean revoked, List<ItemRow> items) {
    }

    record ItemRow(String skuNo, String title, String spec, int qty) {
    }

    /**
     * 开单并当场过账。
     *
     * @return 出库单号
     * @throws ai.neargo.inventory.api.InventoryException {@code NOT_FOUND} 有一件货没账（整单不扣）；{@code BAD_REQUEST} 没有行或件数不为正
     */
    String sell(String ownerId, String locationId, List<SaleLine> lines, String remark, String operator);

    /** 这个库位某个业务日（统一业务时区，空 = 业务今天）已过账的线下卖出，新的在前；{@code locationId} 为空返回空 */
    List<SaleRow> list(String ownerId, String locationId, LocalDate day);

    /**
     * 撤销一笔：锁住原单后再查有没有退回单，按原单行开 {@code OFFLINE_RETURN} 入库单过账。
     *
     * @return 退回入库单号
     * @throws ai.neargo.inventory.api.InventoryException {@code NOT_FOUND} 原单不存在 / 不在这个库位；{@code BAD_REQUEST} 已撤过
     */
    String revoke(String ownerId, String locationId, String docNo, String operator);
}
