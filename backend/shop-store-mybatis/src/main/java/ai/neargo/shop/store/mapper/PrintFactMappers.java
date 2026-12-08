package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.BizPrintFact;

/**
 * 营业日与凭证：打印事实。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class PrintFactMappers {

    private PrintFactMappers() {
    }

    /** {@code biz_print_fact} */
    public interface PrintFactMapper extends TradeTableMapper<BizPrintFact> {
    }
}
