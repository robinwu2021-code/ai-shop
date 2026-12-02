package ai.neargo.shop.product.port;

import ai.neargo.shop.product.policy.SpecDimRules;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Reads original value/dimension facts with explicit ownership on both sides of the reference. */
@Component
public class SpecValueCatalogQueryPortImpl implements SpecValueCatalogQueryPort {
    private final SpecDimMapper dims;
    private final SpecValueMapper values;

    public SpecValueCatalogQueryPortImpl(SpecDimMapper dims, SpecValueMapper values) {
        this.dims = dims;
        this.values = values;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public List<SpecValueFact> getValues(String entity, List<String> numbers) {
        SpecValueCatalogQueryPort.validateLookup(entity, numbers);
        return DataScopeContext.executeWithoutScope(() -> {
            var rows = values.selectList(Wrappers.<PrdSpecValue>lambdaQuery()
                    .select(PrdSpecValue::getValueNo, PrdSpecValue::getDimNo, PrdSpecValue::getLabel,
                            PrdSpecValue::getScope, PrdSpecValue::getEntityNo, PrdSpecValue::getVersion,
                            PrdSpecValue::getStatus)
                    .in(PrdSpecValue::getValueNo, numbers).eq(PrdSpecValue::getStatus, SpecDimRules.ACTIVE)
                    .and(q -> q.isNull(PrdSpecValue::getMergedInto).or().eq(PrdSpecValue::getMergedInto, ""))
                    .and(q -> q.eq(PrdSpecValue::getScope, SpecDimRules.PLATFORM).or(n ->
                            n.eq(PrdSpecValue::getScope, SpecDimRules.MERCHANT).eq(PrdSpecValue::getEntityNo, entity)))
                    .orderByAsc(PrdSpecValue::getValueNo)).stream()
                    .filter(row -> numbers.contains(row.getValueNo()) && SpecDimRules.ACTIVE.equals(row.getStatus())
                            && visible(entity, row.getScope(), row.getEntityNo())).toList();
            if (rows.isEmpty()) return List.of();
            var dimNos = rows.stream().map(PrdSpecValue::getDimNo).distinct().toList();
            var byDim = dims.selectList(Wrappers.<PrdSpecDim>lambdaQuery()
                    .select(PrdSpecDim::getDimNo, PrdSpecDim::getName, PrdSpecDim::getValueType,
                            PrdSpecDim::getUsageType, PrdSpecDim::getScope, PrdSpecDim::getEntityNo,
                            PrdSpecDim::getVersion, PrdSpecDim::getStatus)
                    .in(PrdSpecDim::getDimNo, dimNos).eq(PrdSpecDim::getStatus, SpecDimRules.ACTIVE)
                    .in(PrdSpecDim::getValueType, SpecDimRules.ENUM, SpecDimRules.QUANT)
                    .in(PrdSpecDim::getUsageType, SpecDimRules.SALE, SpecDimRules.PROP)
                    .and(q -> q.eq(PrdSpecDim::getScope, SpecDimRules.PLATFORM).or(n ->
                            n.eq(PrdSpecDim::getScope, SpecDimRules.MERCHANT).eq(PrdSpecDim::getEntityNo, entity))))
                    .stream().filter(d -> SpecDimRules.ACTIVE.equals(d.getStatus())
                            && visible(entity, d.getScope(), d.getEntityNo())
                            && (SpecDimRules.ENUM.equals(d.getValueType()) || SpecDimRules.QUANT.equals(d.getValueType()))
                            && (SpecDimRules.SALE.equals(d.getUsageType()) || SpecDimRules.PROP.equals(d.getUsageType())))
                    .collect(Collectors.toMap(PrdSpecDim::getDimNo, d -> d));
            return rows.stream().filter(v -> byDim.containsKey(v.getDimNo())).map(v -> {
                var dim = byDim.get(v.getDimNo());
                return new SpecValueFact(v.getValueNo(), dim.getDimNo(), v.getLabel(), dim.getName(),
                        dim.getValueType(), dim.getUsageType(), v.getScope(), v.getEntityNo(), dim.getScope(),
                        dim.getEntityNo(), v.getVersion(), dim.getVersion());
            }).toList();
        });
    }
    // Original dictionary columns may use case-insensitive database collations; Java identities stay exact.
    private static boolean visible(String entity, String scope, String owner) {
        return SpecDimRules.PLATFORM.equals(scope) || SpecDimRules.MERCHANT.equals(scope) && entity.equals(owner);
    }

}
