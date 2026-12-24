package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.IndustryCatalogSqlMapper;
import ai.neargo.shop.product.policy.SpecDimRules;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 单项与组合加料都是 {@code prd_spec_dim} 的一行，类型、计价 SKU、库存方式、已发布版本放在 {@code selection_rules}；
 * 组合明细是它下面的 {@code prd_spec_value}，取值码就是成员编号，唯一键保证成员不重复。
 */
@Component
public class ModifierPortImpl implements ModifierPort {
    static final String SCOPE = "MCH_MODIFIER";
    private static final String TENANT = "MAIN";
    private static final String MODIFIER = "MODIFIER";
    /** 库里是六位小数，对外一直是三位，发布快照的摘要也按三位算 */
    private static final int QUANTITY_SCALE = 3;

    /** {@code selection_rules} 的内容。 */
    private record Extra(String kind, String salesSkuNo, String inventoryMode, String publishedRevisionNo) { }

    private final SpecDimMapper dims;
    private final SpecValueMapper values;
    private final IndustryCatalogSqlMapper sql;
    private final ObjectMapper json;
    /** 加锁的读要在调用方已开的商品事务里，没有就报错：出了事务锁立刻放掉，等于没锁 */
    private final TransactionTemplate callerTransaction;

    public ModifierPortImpl(SpecDimMapper dims, SpecValueMapper values, IndustryCatalogSqlMapper sql,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.dims = dims;
        this.values = values;
        this.sql = sql;
        this.json = json;
        this.callerTransaction = new TransactionTemplate(products);
        this.callerTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    @Override
    public Modifier modifier(String entityNo, String modifierNo, boolean lock) {
        var row = row(entityNo, modifierNo, lock);
        return row == null ? null : modifier(row);
    }

    @Override
    public ModifierPage page(String entityNo, int page, int size) {
        var result = DataScopeContext.executeWithoutScope(() -> dims.selectPage(new Page<PrdSpecDim>(page, size),
                dimQuery(entityNo).orderByAsc(PrdSpecDim::getDimNo)));
        return new ModifierPage(result.getRecords().stream().map(this::modifier).toList(), result.getTotal());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insert(Modifier modifier) {
        var row = new PrdSpecDim();
        row.setTenantNo(TENANT);
        row.setEntityNo(modifier.entityNo());
        row.setDimNo(modifier.modifierNo());
        row.setCode(modifier.modifierNo());
        row.setScope(SCOPE);
        row.setUsageType(MODIFIER);
        row.setVersion(modifier.version());
        fill(row, modifier);
        dims.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean update(Modifier modifier) {
        var row = row(modifier.entityNo(), modifier.modifierNo(), true);
        if (row == null || row.getVersion() != modifier.version()) {
            return false;
        }
        fill(row, modifier);
        return DataScopeContext.executeWithoutScope(() -> dims.updateById(row)) == 1;
    }

    @Override
    public List<Member> members(String entityNo, Collection<String> comboNos) {
        if (comboNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> values.selectList(Wrappers.<PrdSpecValue>lambdaQuery()
                .eq(PrdSpecValue::getTenantNo, TENANT).eq(PrdSpecValue::getEntityNo, entityNo)
                .eq(PrdSpecValue::getScope, SCOPE).in(PrdSpecValue::getDimNo, comboNos)
                .orderByAsc(PrdSpecValue::getCode))).stream()
                .map(row -> new Member(row.getDimNo(), row.getValueNo(), row.getCode(),
                        row.getDefaultQty().setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY))).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replaceMembers(String entityNo, String comboNo, List<Member> members) {
        DataScopeContext.executeWithoutScope(() -> sql.deleteOptionValues(entityNo, comboNo, SCOPE));
        for (var member : members) {
            var row = new PrdSpecValue();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setDimNo(comboNo);
            row.setValueNo(member.componentNo());
            row.setCode(member.memberNo());
            row.setScope(SCOPE);
            row.setStatus(SpecDimRules.ACTIVE);
            row.setDefaultQty(member.quantity());
            values.insert(row);
        }
    }

    private PrdSpecDim row(String entityNo, String modifierNo, boolean lock) {
        var query = dimQuery(entityNo).eq(PrdSpecDim::getDimNo, modifierNo);
        if (!lock) {
            return DataScopeContext.executeWithoutScope(() -> dims.selectOne(query));
        }
        query.last("FOR UPDATE");
        return callerTransaction.execute(s -> DataScopeContext.executeWithoutScope(() -> dims.selectOne(query)));
    }

    private static LambdaQueryWrapper<PrdSpecDim> dimQuery(String entityNo) {
        return Wrappers.<PrdSpecDim>lambdaQuery().eq(PrdSpecDim::getTenantNo, TENANT)
                .eq(PrdSpecDim::getEntityNo, entityNo).eq(PrdSpecDim::getScope, SCOPE)
                .eq(PrdSpecDim::getUsageType, MODIFIER);
    }

    private void fill(PrdSpecDim row, Modifier modifier) {
        row.setName(modifier.name());
        row.setStatus(modifier.status());
        row.setSelectionRules(json.writeValueAsString(new Extra(modifier.kind(), modifier.salesSkuNo(),
                modifier.inventoryMode(), modifier.publishedRevisionNo())));
    }

    private Modifier modifier(PrdSpecDim row) {
        var extra = json.readValue(row.getSelectionRules(), Extra.class);
        return new Modifier(row.getEntityNo(), row.getDimNo(), row.getName(), extra.kind(), extra.salesSkuNo(),
                extra.inventoryMode(), row.getStatus(), extra.publishedRevisionNo(), row.getVersion());
    }
}
