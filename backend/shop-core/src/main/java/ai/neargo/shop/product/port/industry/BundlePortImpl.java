package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.IndustryCatalogSqlMapper;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.store.entity.PrdBundleChoice;
import ai.neargo.shop.store.entity.PrdBundleGroup;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.mapper.GoodsMappers.BundleChoiceMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.BundleGroupMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
 * 套餐头落在 {@code prd_spec_dim}：{@code prd_sku} 每个市场一行，状态与版本又随零售改价走，放不下草稿。
 * 配置版本与已发布版本放在 {@code selection_rules}。
 */
@Component
public class BundlePortImpl implements BundlePort {
    static final String SCOPE = "MCH_BUNDLE";
    private static final String TENANT = "MAIN";
    private static final String BUNDLE = "BUNDLE";

    /** {@code selection_rules} 的内容。 */
    private record Extra(long configVersion, String publishedRevisionNo) { }

    private final SpecDimMapper dims;
    private final BundleGroupMapper groups;
    private final BundleChoiceMapper choices;
    private final IndustryCatalogSqlMapper sql;
    private final ObjectMapper json;
    /** 加锁的读要在调用方已开的商品事务里，没有就报错：出了事务锁立刻放掉，等于没锁 */
    private final TransactionTemplate callerTransaction;

    public BundlePortImpl(SpecDimMapper dims, BundleGroupMapper groups, BundleChoiceMapper choices,
            IndustryCatalogSqlMapper sql, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.dims = dims;
        this.groups = groups;
        this.choices = choices;
        this.sql = sql;
        this.json = json;
        this.callerTransaction = new TransactionTemplate(products);
        this.callerTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    @Override
    public Head head(String entityNo, String skuNo, boolean lock) {
        var row = row(entityNo, skuNo, lock);
        return row == null ? null : head(row);
    }

    @Override
    public List<Head> heads(String entityNo, Collection<String> skuNos, boolean lock) {
        if (skuNos.isEmpty()) {
            return List.of();
        }
        var query = dimQuery(entityNo).in(PrdSpecDim::getDimNo, skuNos).orderByAsc(PrdSpecDim::getDimNo);
        if (!lock) {
            return heads(query);
        }
        query.last("FOR UPDATE");
        return callerTransaction.execute(s -> heads(query));
    }

    @Override
    public HeadPage page(String entityNo, int page, int size) {
        var result = DataScopeContext.executeWithoutScope(() -> dims.selectPage(new Page<PrdSpecDim>(page, size),
                dimQuery(entityNo).orderByAsc(PrdSpecDim::getDimNo)));
        return new HeadPage(result.getRecords().stream().map(this::head).toList(), result.getTotal());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insertHead(Head head) {
        var row = new PrdSpecDim();
        row.setTenantNo(TENANT);
        row.setEntityNo(head.entityNo());
        row.setDimNo(head.skuNo());
        row.setCode(head.skuNo());
        row.setScope(SCOPE);
        row.setUsageType(BUNDLE);
        row.setVersion(head.version());
        fill(row, head);
        dims.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean updateHead(Head head) {
        var row = row(head.entityNo(), head.skuNo(), true);
        if (row == null || row.getVersion() != head.version()) {
            return false;
        }
        fill(row, head);
        return DataScopeContext.executeWithoutScope(() -> dims.updateById(row)) == 1;
    }

    @Override
    public Definition definition(String entityNo, String skuNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            var children = groups.selectList(Wrappers.<PrdBundleGroup>lambdaQuery()
                    .eq(PrdBundleGroup::getTenantNo, TENANT)
                    .eq(PrdBundleGroup::getEntityNo, entityNo).eq(PrdBundleGroup::getBundleSkuNo, skuNo)
                    .orderByAsc(PrdBundleGroup::getSortNo, PrdBundleGroup::getGroupNo));
            var numbers = children.stream().map(PrdBundleGroup::getGroupNo).toList();
            var options = numbers.isEmpty() ? List.<PrdBundleChoice>of()
                    : choices.selectList(Wrappers.<PrdBundleChoice>lambdaQuery()
                            .eq(PrdBundleChoice::getTenantNo, TENANT)
                            .eq(PrdBundleChoice::getEntityNo, entityNo).in(PrdBundleChoice::getGroupNo, numbers)
                            .orderByAsc(PrdBundleChoice::getGroupNo, PrdBundleChoice::getSortNo,
                                    PrdBundleChoice::getChoiceNo));
            return new Definition(
                    children.stream().map(g -> new Group(g.getGroupNo(), g.getName(), g.getMinQty(), g.getMaxQty(),
                            g.getBaseSkuNo(), g.getSortNo())).toList(),
                    options.stream().map(c -> new Choice(c.getChoiceNo(), c.getGroupNo(), c.getSkuNo(),
                            c.getUnitsPerPick(), c.getPriceMode(), c.getDefaultQty(), c.getMinQty(), c.getMaxQty(),
                            c.getSortNo())).toList());
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replaceDefinition(String entityNo, String skuNo, Definition definition) {
        DataScopeContext.executeWithoutScope(() -> {
            sql.deleteBundleChoices(entityNo, skuNo);
            return sql.deleteBundleGroups(entityNo, skuNo);
        });
        for (var group : definition.groups()) {
            var row = new PrdBundleGroup();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setGroupNo(group.groupNo());
            row.setBundleSkuNo(skuNo);
            row.setName(group.name());
            row.setMinQty(group.minQty());
            row.setMaxQty(group.maxQty());
            row.setBaseSkuNo(group.baseSkuNo());
            row.setSortNo(group.sortNo());
            groups.insert(row);
        }
        for (var choice : definition.choices()) {
            var row = new PrdBundleChoice();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setChoiceNo(choice.choiceNo());
            row.setGroupNo(choice.groupNo());
            row.setSkuNo(choice.skuNo());
            row.setUnitsPerPick(choice.unitsPerPick());
            row.setPriceMode(choice.priceMode());
            row.setDefaultQty(choice.defaultQty());
            row.setMinQty(choice.minQty());
            row.setMaxQty(choice.maxQty());
            row.setSortNo(choice.sortNo());
            choices.insert(row);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean usedAsMember(String entityNo, String skuNo) {
        return DataScopeContext.executeWithoutScope(() -> !choices.selectList(Wrappers.<PrdBundleChoice>lambdaQuery()
                        .eq(PrdBundleChoice::getTenantNo, TENANT)
                        .eq(PrdBundleChoice::getEntityNo, entityNo).eq(PrdBundleChoice::getSkuNo, skuNo)
                        .last("FOR UPDATE")).isEmpty()
                || !groups.selectList(Wrappers.<PrdBundleGroup>lambdaQuery()
                        .eq(PrdBundleGroup::getTenantNo, TENANT)
                        .eq(PrdBundleGroup::getEntityNo, entityNo).eq(PrdBundleGroup::getBaseSkuNo, skuNo)
                        .last("FOR UPDATE")).isEmpty());
    }

    private List<Head> heads(LambdaQueryWrapper<PrdSpecDim> query) {
        return DataScopeContext.executeWithoutScope(() -> dims.selectList(query)).stream().map(this::head).toList();
    }

    private PrdSpecDim row(String entityNo, String skuNo, boolean lock) {
        var query = dimQuery(entityNo).eq(PrdSpecDim::getDimNo, skuNo);
        if (!lock) {
            return DataScopeContext.executeWithoutScope(() -> dims.selectOne(query));
        }
        query.last("FOR UPDATE");
        return callerTransaction.execute(s -> DataScopeContext.executeWithoutScope(() -> dims.selectOne(query)));
    }

    private static LambdaQueryWrapper<PrdSpecDim> dimQuery(String entityNo) {
        return Wrappers.<PrdSpecDim>lambdaQuery().eq(PrdSpecDim::getTenantNo, TENANT)
                .eq(PrdSpecDim::getEntityNo, entityNo).eq(PrdSpecDim::getScope, SCOPE)
                .eq(PrdSpecDim::getUsageType, BUNDLE);
    }

    private void fill(PrdSpecDim row, Head head) {
        row.setStatus(head.status());
        row.setSelectionRules(json.writeValueAsString(new Extra(head.configVersion(), head.publishedRevisionNo())));
    }

    private Head head(PrdSpecDim row) {
        var extra = json.readValue(row.getSelectionRules(), Extra.class);
        return new Head(row.getEntityNo(), row.getDimNo(), extra.configVersion(), row.getStatus(),
                extra.publishedRevisionNo(), row.getVersion());
    }
}
