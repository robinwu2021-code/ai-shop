package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdVisit;
import ai.neargo.shop.store.entity.OrdVisitLine;
import ai.neargo.shop.store.entity.OrdVisitAttendee;

/**
 * 到店单：到店单、行归属、同行人。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class VisitMappers {

    private VisitMappers() {
    }

    /** {@code ord_visit} */
    public interface VisitMapper extends TradeTableMapper<OrdVisit> {
    }

    /** {@code ord_visit_line} */
    public interface VisitLineMapper extends TradeTableMapper<OrdVisitLine> {
    }

    /** {@code ord_visit_attendee} */
    public interface VisitAttendeeMapper extends TradeTableMapper<OrdVisitAttendee> {
    }
}
