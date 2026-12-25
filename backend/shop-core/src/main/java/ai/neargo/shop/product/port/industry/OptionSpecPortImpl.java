package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.IndustryCatalogSqlMapper;
import ai.neargo.shop.product.policy.SpecDimRules;
import ai.neargo.shop.product.policy.SpecUsages;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecUsage;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecUsageMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** 选配落在规格表上：归属固定写 {@link #SCOPE}，零售规格库只查 PLATFORM / MERCHANT，互不可见。 */
@Component
public class OptionSpecPortImpl implements OptionSpecPort {
    static final String SCOPE = "MCH_OPTION";
    private static final String TENANT = "MAIN";
    private static final String OPTION = "OPTION";
    private static final String GOODS = "GOODS";

    private final SpecDimMapper dims;
    private final SpecValueMapper values;
    private final SpecUsageMapper usages;
    private final IndustryCatalogSqlMapper sql;
    private final ObjectMapper json;
    private final CallerTransaction caller;

    public OptionSpecPortImpl(SpecDimMapper dims, SpecValueMapper values, SpecUsageMapper usages,
            IndustryCatalogSqlMapper sql, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.dims = dims;
        this.values = values;
        this.usages = usages;
        this.sql = sql;
        this.json = json;
        this.caller = new CallerTransaction(products);
    }

    @Override
    public Group group(String entityNo, String groupNo, boolean lock) {
        return group(dim(entityNo, groupNo, lock));
    }

    @Override
    public List<Group> groups(String entityNo, Collection<String> groupNos) {
        if (groupNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> dims.selectList(dimQuery(entityNo)
                .in(PrdSpecDim::getDimNo, groupNos).orderByAsc(PrdSpecDim::getDimNo))).stream()
                .map(this::group).toList();
    }

    @Override
    public GroupPage page(String entityNo, int page, int size) {
        var result = DataScopeContext.executeWithoutScope(() -> dims.selectPage(new Page<PrdSpecDim>(page, size),
                dimQuery(entityNo).orderByAsc(PrdSpecDim::getDimNo)));
        return new GroupPage(result.getRecords().stream().map(this::group).toList(), result.getTotal());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insertGroup(Group group) {
        var row = new PrdSpecDim();
        row.setTenantNo(TENANT);
        row.setEntityNo(group.entityNo());
        row.setDimNo(group.groupNo());
        row.setCode(group.groupNo());
        row.setScope(SCOPE);
        row.setUsageType(OPTION);
        row.setValueType("ENUM");
        row.setVersion(group.version());
        fill(row, group);
        dims.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean updateGroup(Group group) {
        var row = dim(group.entityNo(), group.groupNo(), true);
        if (row == null || row.getVersion() == null || row.getVersion() != group.version()) {
            return false;
        }
        fill(row, group);
        return DataScopeContext.executeWithoutScope(() -> dims.updateById(row)) == 1;
    }

    @Override
    public List<Item> items(String entityNo, Collection<String> groupNos) {
        if (groupNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> values.selectList(valueQuery(entityNo)
                .in(PrdSpecValue::getDimNo, groupNos)
                .orderByAsc(PrdSpecValue::getSort, PrdSpecValue::getValueNo))).stream().map(this::item).toList();
    }

    @Override
    public Item item(String entityNo, String itemNo, boolean lock) {
        var query = valueQuery(entityNo).eq(PrdSpecValue::getValueNo, itemNo);
        query.last(lock, "FOR UPDATE");
        var row = caller.read(lock, () -> DataScopeContext.executeWithoutScope(() -> values.selectOne(query)));
        return row == null ? null : item(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replaceItems(String entityNo, String groupNo, List<Item> items) {
        DataScopeContext.executeWithoutScope(() -> sql.deleteOptionValues(entityNo, groupNo, SCOPE));
        for (var item : items) {
            var row = new PrdSpecValue();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setDimNo(groupNo);
            row.setValueNo(item.itemNo());
            row.setCode(item.itemNo());
            row.setScope(SCOPE);
            row.setStatus(SpecDimRules.ACTIVE);
            row.setAliases(json.writeValueAsString(List.of(item.sourceKind() + ":" + item.sourceNo())));
            row.setMinQty(item.minQty());
            row.setMaxQty(item.maxQty());
            row.setDefaultQty(item.defaultQty());
            row.setSort(item.sortNo());
            values.insert(row);
        }
    }

    @Override
    public List<Link> linksOfGoods(String entityNo, String goodsNo, boolean lock) {
        return links(usageQuery(entityNo).eq(PrdSpecUsage::getScopeRef, goodsNo)
                .orderByAsc(PrdSpecUsage::getSort, PrdSpecUsage::getDimNo), lock);
    }

    @Override
    public List<Link> linksOfGroup(String entityNo, String groupNo, boolean lock) {
        return links(usageQuery(entityNo).eq(PrdSpecUsage::getDimNo, groupNo)
                .orderByAsc(PrdSpecUsage::getScopeRef), lock);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void addLink(String entityNo, Link link) {
        var row = new PrdSpecUsage();
        row.setTenantNo(TENANT);
        row.setEntityNo(entityNo);
        row.setScopeType(GOODS);
        row.setScopeRef(link.goodsNo());
        row.setDimNo(link.groupNo());
        row.setUsageType(OPTION);
        row.setSort(link.sortNo());
        row.setStatus(SpecUsages.ACTIVE);
        // 空串才受唯一键约束；NULL 不受约束，会挂出重复的组
        row.setValueNo("");
        usages.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void removeLink(String entityNo, String groupNo, String goodsNo) {
        DataScopeContext.executeWithoutScope(() -> sql.deleteOptionUsage(entityNo, goodsNo, groupNo));
    }

    private PrdSpecDim dim(String entityNo, String groupNo, boolean lock) {
        var query = dimQuery(entityNo).eq(PrdSpecDim::getDimNo, groupNo);
        query.last(lock, "FOR UPDATE");
        return caller.read(lock, () -> DataScopeContext.executeWithoutScope(() -> dims.selectOne(query)));
    }

    private static LambdaQueryWrapper<PrdSpecDim> dimQuery(String entityNo) {
        return Wrappers.<PrdSpecDim>lambdaQuery().eq(PrdSpecDim::getTenantNo, TENANT)
                .eq(PrdSpecDim::getEntityNo, entityNo).eq(PrdSpecDim::getScope, SCOPE)
                .eq(PrdSpecDim::getUsageType, OPTION);
    }

    private static LambdaQueryWrapper<PrdSpecValue> valueQuery(String entityNo) {
        return Wrappers.<PrdSpecValue>lambdaQuery().eq(PrdSpecValue::getTenantNo, TENANT)
                .eq(PrdSpecValue::getEntityNo, entityNo).eq(PrdSpecValue::getScope, SCOPE);
    }

    private static LambdaQueryWrapper<PrdSpecUsage> usageQuery(String entityNo) {
        return Wrappers.<PrdSpecUsage>lambdaQuery().eq(PrdSpecUsage::getTenantNo, TENANT)
                .eq(PrdSpecUsage::getEntityNo, entityNo).eq(PrdSpecUsage::getScopeType, GOODS)
                .eq(PrdSpecUsage::getUsageType, OPTION);
    }

    private List<Link> links(LambdaQueryWrapper<PrdSpecUsage> query, boolean lock) {
        query.last(lock, "FOR UPDATE");
        return caller.read(lock, () -> DataScopeContext.executeWithoutScope(() -> usages.selectList(query))).stream()
                .map(row -> new Link(row.getScopeRef(), row.getDimNo(), row.getSort())).toList();
    }

    private void fill(PrdSpecDim row, Group group) {
        row.setName(group.name());
        row.setMinQty(group.minQty());
        row.setMaxQty(group.maxQty());
        row.setStatus(group.status());
        var rules = json.createObjectNode();
        rules.set("rules", json.readTree(group.selectionRules()));
        if (group.publishedRevisionNo() != null) {
            rules.put("publishedRevisionNo", group.publishedRevisionNo());
        }
        row.setSelectionRules(json.writeValueAsString(rules));
    }

    private Group group(PrdSpecDim row) {
        if (row == null) {
            return null;
        }
        var stored = json.readTree(row.getSelectionRules());
        var published = stored.get("publishedRevisionNo");
        return new Group(row.getEntityNo(), row.getDimNo(), row.getName(), row.getMinQty(), row.getMaxQty(),
                row.getStatus(), json.writeValueAsString(stored.get("rules")),
                published == null ? null : published.asString(), row.getVersion());
    }

    private Item item(PrdSpecValue row) {
        String source = json.readValue(row.getAliases(), String[].class)[0];
        int split = source.indexOf(':');
        return new Item(row.getDimNo(), row.getValueNo(), source.substring(0, split), source.substring(split + 1),
                row.getMinQty(), row.getMaxQty(), row.getDefaultQty(), row.getSort());
    }
}
