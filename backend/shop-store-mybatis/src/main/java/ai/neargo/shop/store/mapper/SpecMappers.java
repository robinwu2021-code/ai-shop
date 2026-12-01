package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.entity.PrdSpecUsage;

/**
 * 规格库：维度、取值、使用范围。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link ProductTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class SpecMappers {

    private SpecMappers() {
    }

    /** {@code prd_spec_dim} */
    public interface SpecDimMapper extends ProductTableMapper<PrdSpecDim> {
    }

    /** {@code prd_spec_value} */
    public interface SpecValueMapper extends ProductTableMapper<PrdSpecValue> {
    }

    /** {@code prd_spec_usage} */
    public interface SpecUsageMapper extends ProductTableMapper<PrdSpecUsage> {
    }
}
