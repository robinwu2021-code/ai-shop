package ai.neargo.shop.product.legacy;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 退役表的 Mapper（库存同步开关、写回明细）。这几张表不在门店交易库（05-n_trade）里，
 * 随 C4 下线整包删除；仍走全局扫描、绑定主库工厂，与搬家前一致。新代码不要再引用。
 */
public final class LegacyStockMappers {

    private LegacyStockMappers() {
    }

    /** 门店库存同步开关与期初对齐（V346）。每店一行 */
    public interface StoreStockSyncMapper extends BaseMapper<PrdStoreStockSync> {
    }

    /** 写回明细（V346）。唯一键即幂等键 */
    public interface StockSyncLogMapper extends BaseMapper<PrdStockSyncLog> {
    }
}
