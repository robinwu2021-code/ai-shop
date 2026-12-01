package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.CmtArrivalBatch;
import ai.neargo.shop.store.entity.CmtPeriod;
import ai.neargo.shop.store.entity.CmtPickupPoint;

/**
 * 社区团购：自提点、团期、到货批次。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class CommunityMappers {

    private CommunityMappers() {
    }

    /** {@code cmt_arrival_batch} */
    public interface ArrivalBatchMapper extends TradeTableMapper<CmtArrivalBatch> {
    }

    /** {@code cmt_period} */
    public interface PeriodMapper extends TradeTableMapper<CmtPeriod> {
    }

    /** {@code cmt_pickup_point} */
    public interface PickupPointMapper extends TradeTableMapper<CmtPickupPoint> {
    }
}
