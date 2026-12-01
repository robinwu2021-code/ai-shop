package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdFulfillment;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.entity.OrdExecution;

/**
 * 履约与执行：履约单、履约单元、执行。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class FulfillmentMappers {

    private FulfillmentMappers() {
    }

    /** {@code ord_fulfillment} */
    public interface FulfillmentMapper extends TradeTableMapper<OrdFulfillment> {
    }

    /** {@code ord_fulfillment_unit} */
    public interface FulfillmentUnitMapper extends TradeTableMapper<OrdFulfillmentUnit> {
    }

    /** {@code ord_execution} */
    public interface ExecutionMapper extends TradeTableMapper<OrdExecution> {
    }
}
