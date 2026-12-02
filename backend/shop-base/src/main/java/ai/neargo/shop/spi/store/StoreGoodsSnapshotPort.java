package ai.neargo.shop.spi.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 行业插件取门店商品行做离线快照（餐饮菜单），由商品域实现。
 *
 * <p>只按 SKU 号翻页：插件那边还有自己的状态（售罄）要叠上去，变更时间对不齐两边，
 * 所以菜单快照的增量回「这批菜的全部行（含已下架）」—— 是变更的超集，端上 upsert 结果一样。
 */
public interface StoreGoodsSnapshotPort {

    record GoodsRow(String skuNo, String goodsNo, String name, long priceMinor, String categoryNo,
                    String categoryName, boolean gone, LocalDateTime changedAt) {}

    /**
     * @param goodsNos    只取这些商品（空集合直接回空）
     * @param includeGone true 时连下架 / 停用 / 删除的行也回（{@code gone=true}）
     * @param afterSkuNo  上一页最后一个 SKU 号，首页为空
     */
    List<GoodsRow> rows(StoreSnapshotSource.Scope scope, Collection<String> goodsNos, boolean includeGone,
                        String afterSkuNo, int limit);
}
