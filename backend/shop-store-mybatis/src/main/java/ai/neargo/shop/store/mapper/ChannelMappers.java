package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.ChnConnection;
import ai.neargo.shop.store.entity.ChnResourceMapping;
import ai.neargo.shop.store.entity.ChnCatalogScope;
import ai.neargo.shop.store.entity.ChnAccount;
import ai.neargo.shop.store.entity.ChnOrder;

/**
 * 渠道：连接、资源映射、同步范围、账号、渠道订单。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class ChannelMappers {

    private ChannelMappers() {
    }

    /** {@code chn_connection} */
    public interface ConnectionMapper extends TradeTableMapper<ChnConnection> {
    }

    /** {@code chn_resource_mapping} */
    public interface ResourceMappingMapper extends TradeTableMapper<ChnResourceMapping> {
    }

    /** {@code chn_catalog_scope} */
    public interface CatalogScopeMapper extends TradeTableMapper<ChnCatalogScope> {
    }

    /** {@code chn_account} */
    public interface AccountMapper extends TradeTableMapper<ChnAccount> {
    }

    /** {@code chn_order} */
    public interface OrderMapper extends TradeTableMapper<ChnOrder> {
    }
}
