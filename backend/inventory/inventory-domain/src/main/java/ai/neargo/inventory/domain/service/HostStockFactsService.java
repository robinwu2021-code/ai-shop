package ai.neargo.inventory.domain.service;

import java.util.Collection;
import java.util.List;

/**
 * 宿主按自己的编号问库存事实（TDD-进销存独立服务与多业态 §2.29）：某店某几件货现在多少、某张单动了哪几件货。
 * 语义与内嵌 {@code InventoryAclService#stockAt / postedLines} 相同，只是按业主号与宿主编号（服务投影的 external_ref
 * 与内嵌时期的 SKU 映射都认）。
 */
public interface HostStockFactsService {

    /**
     * 按门店实际出货的库位（门店共用货源时落到货源仓；门店没有库位按默认库位）取数。
     * 物料没有的、余额带小数（非整件）的不在结果里；没有余额行按 0。
     */
    List<StockAtRow> stockAt(String ownerId, String storeRef, Collection<String> itemRefs);

    /** 这张单在流水里动到的物料宿主编号（去重）；物料没有宿主编号的不返回 */
    List<String> touchedItemRefs(String ownerId, String docNo);

    /** 可用 = 实存 − 占用 − 安全库存，不小于 0 */
    record StockAtRow(String itemRef, int onHand, int reserved, int safety, int available, long version) {
        public static StockAtRow of(String itemRef, int onHand, int reserved, int safety, long version) {
            return new StockAtRow(itemRef, onHand, reserved, safety, Math.max(0, onHand - reserved - safety), version);
        }
    }
}
