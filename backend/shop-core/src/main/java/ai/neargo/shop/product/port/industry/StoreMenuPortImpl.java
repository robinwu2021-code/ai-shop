package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.StoreMenuSqlMapper;
import ai.neargo.shop.product.policy.StoreCatalogKinds;
import ai.neargo.shop.product.policy.StoreCatalogStages;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdCatalogItemSku;
import ai.neargo.shop.store.entity.PrdCatalogSchedule;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemSkuMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogScheduleMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCatalogMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCategoryMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐牌与零售销售目录同表：餐牌行必有 {@code catalog_type}，零售行没有，两边都按它过滤。
 * 草稿一行（stage=DRAFT），条目与时段挂在草稿行的 {@code catalog_version_no} 上。
 */
@Component
public class StoreMenuPortImpl implements StoreMenuPort {
    private static final String TENANT = "MAIN";
    private static final String EXPLICIT = "EXPLICIT";
    private static final String PRICE_ONLY = "PRICE";
    private static final String WEEKLY = "WEEKLY";
    private static final String EXCEPTION = "EXCEPTION";
    /** option_dim_nos 的列宽 */
    private static final int OPTION_WIDTH = 512;

    private final StoreCatalogMapper catalogs;
    private final StoreCategoryMapper categories;
    private final CatalogItemMapper items;
    private final CatalogItemSkuMapper skus;
    private final CatalogScheduleMapper schedules;
    private final StoreMenuSqlMapper sql;
    private final ObjectMapper json;
    private final CallerTransaction caller;

    public StoreMenuPortImpl(StoreCatalogMapper catalogs, StoreCategoryMapper categories, CatalogItemMapper items,
            CatalogItemSkuMapper skus, CatalogScheduleMapper schedules, StoreMenuSqlMapper sql, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.catalogs = catalogs;
        this.categories = categories;
        this.items = items;
        this.skus = skus;
        this.schedules = schedules;
        this.sql = sql;
        this.json = json;
        this.caller = new CallerTransaction(products);
    }

    @Override
    public Head menu(String entityNo, String storeNo, String menuNo, boolean lock) {
        var query = drafts(entityNo).eq(PrdStoreCatalog::getStoreNo, storeNo)
                .eq(PrdStoreCatalog::getCatalogNo, menuNo);
        query.last(lock, "FOR UPDATE");
        var row = caller.read(lock, () -> DataScopeContext.executeWithoutScope(() -> catalogs.selectOne(query)));
        return row == null ? null : head(row);
    }

    @Override
    public HeadPage page(String entityNo, String storeNo, String status, String keyword, int page, int size) {
        var query = drafts(entityNo).eq(PrdStoreCatalog::getStoreNo, storeNo);
        if (status != null) {
            query.eq(PrdStoreCatalog::getStatus, DISABLED.equals(status) ? DISABLED : StoreCatalogKinds.STATUS_ENABLED)
                    .isNotNull(PUBLISHED.equals(status), PrdStoreCatalog::getPublishedAt)
                    .isNull(DRAFT.equals(status), PrdStoreCatalog::getPublishedAt);
        }
        if (keyword != null) {
            query.apply("LOCATE({0}, name)>0", keyword);
        }
        var result = DataScopeContext.executeWithoutScope(() -> catalogs.selectPage(
                new Page<PrdStoreCatalog>(page, size), query.orderByAsc(PrdStoreCatalog::getCatalogNo)));
        return new HeadPage(result.getRecords().stream().map(this::head).toList(), result.getTotal());
    }

    @Override
    public List<String> activeMenuNos(String entityNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> catalogs.selectList(drafts(entityNo)
                .select(PrdStoreCatalog::getCatalogNo).eq(PrdStoreCatalog::getStoreNo, storeNo)
                .eq(PrdStoreCatalog::getStatus, StoreCatalogKinds.STATUS_ENABLED)
                .orderByAsc(PrdStoreCatalog::getCatalogNo))).stream()
                .map(PrdStoreCatalog::getCatalogNo).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insert(Head head) {
        var row = new PrdStoreCatalog();
        row.setTenantNo(TENANT);
        row.setEntityNo(head.entityNo());
        row.setStoreNo(head.storeNo());
        row.setCatalogNo(head.menuNo());
        row.setCatalogVersionNo(BizKey.next("PCD"));
        row.setStage(DRAFT);
        row.setName(head.name());
        row.setCatalogType(head.menuType());
        row.setTimezone(head.timezone());
        row.setValidFrom(head.validFrom());
        row.setValidTo(head.validTo());
        row.setPriority(head.priority());
        row.setExclusiveGroup(head.exclusiveGroup());
        row.setOrderSources(json.writeValueAsString(head.orderSources()));
        row.setFulfillments(json.writeValueAsString(head.fulfillments()));
        row.setFrozenContent(head.extension());
        row.setStatus(DISABLED.equals(head.status()) ? DISABLED : StoreCatalogKinds.STATUS_ENABLED);
        row.setPublishedAt(PUBLISHED.equals(head.status()) ? now() : null);
        row.setVersion(head.version());
        catalogs.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean update(Head head, String actor) {
        // 可空列要能清空，所以逐列写；按实体更新会跳过空值
        return DataScopeContext.executeWithoutScope(() -> catalogs.update(null, Wrappers.<PrdStoreCatalog>lambdaUpdate()
                .set(PrdStoreCatalog::getName, head.name())
                .set(PrdStoreCatalog::getCatalogType, head.menuType())
                .set(PrdStoreCatalog::getTimezone, head.timezone())
                .set(PrdStoreCatalog::getValidFrom, head.validFrom())
                .set(PrdStoreCatalog::getValidTo, head.validTo())
                .set(PrdStoreCatalog::getPriority, head.priority())
                .set(PrdStoreCatalog::getExclusiveGroup, head.exclusiveGroup())
                .set(PrdStoreCatalog::getOrderSources, json.writeValueAsString(head.orderSources()))
                .set(PrdStoreCatalog::getFulfillments, json.writeValueAsString(head.fulfillments()))
                .set(PrdStoreCatalog::getFrozenContent, head.extension())
                .set(PrdStoreCatalog::getStatus, DISABLED.equals(head.status()) ? DISABLED : StoreCatalogKinds.STATUS_ENABLED)
                .set(PrdStoreCatalog::getPublishedAt, PUBLISHED.equals(head.status()) ? now() : null)
                .set(PrdStoreCatalog::getUpdatedAt, LocalDateTime.now())
                .set(PrdStoreCatalog::getUpdatedBy, actor)
                .set(PrdStoreCatalog::getVersion, Math.addExact(head.version(), 1))
                .eq(PrdStoreCatalog::getTenantNo, TENANT).eq(PrdStoreCatalog::getEntityNo, head.entityNo())
                .eq(PrdStoreCatalog::getStoreNo, head.storeNo()).eq(PrdStoreCatalog::getCatalogNo, head.menuNo())
                .eq(PrdStoreCatalog::getStage, DRAFT).eq(PrdStoreCatalog::getVersion, head.version()))) == 1;
    }

    @Override
    public List<Category> categories(String entityNo, String menuNo) {
        String draft = draftNo(entityNo, menuNo);
        return DataScopeContext.executeWithoutScope(() -> {
            var rows = items.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                    .eq(PrdCatalogItem::getTenantNo, TENANT).eq(PrdCatalogItem::getEntityNo, entityNo)
                    .eq(PrdCatalogItem::getCatalogVersionNo, draft)
                    .orderByAsc(PrdCatalogItem::getSortNo, PrdCatalogItem::getCatalogItemNo));
            var selected = rows.isEmpty() ? List.<PrdCatalogItemSku>of()
                    : skus.selectList(Wrappers.<PrdCatalogItemSku>lambdaQuery()
                            .eq(PrdCatalogItemSku::getTenantNo, TENANT).eq(PrdCatalogItemSku::getEntityNo, entityNo)
                            .in(PrdCatalogItemSku::getCatalogItemNo,
                                    rows.stream().map(PrdCatalogItem::getCatalogItemNo).toList())
                            .orderByAsc(PrdCatalogItemSku::getSkuNo));
            var bySku = selected.stream().collect(Collectors.groupingBy(PrdCatalogItemSku::getCatalogItemNo));
            return categories.selectList(Wrappers.<PrdStoreCategory>lambdaQuery()
                    .eq(PrdStoreCategory::getTenantNo, TENANT).eq(PrdStoreCategory::getEntityNo, entityNo)
                    .eq(PrdStoreCategory::getCatalogNo, menuNo)
                    .orderByAsc(PrdStoreCategory::getSortNo, PrdStoreCategory::getCategoryNo)).stream()
                    .map(category -> new Category(category.getCategoryNo(), category.getName(), category.getSortNo(),
                            rows.stream().filter(row -> category.getCategoryNo().equals(row.getCategoryNo()))
                                    .map(row -> item(row, bySku.getOrDefault(row.getCatalogItemNo(), List.of())))
                                    .toList())).toList();
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replaceCategories(String entityNo, String storeNo, String menuNo, List<Category> replacement) {
        String draft = draftNo(entityNo, menuNo);
        DataScopeContext.executeWithoutScope(() -> {
            sql.deleteItemSkus(entityNo, draft);
            sql.deleteItems(entityNo, draft);
            return sql.deleteCategories(entityNo, menuNo);
        });
        var placed = new HashSet<String>();
        for (var category : replacement) {
            var row = new PrdStoreCategory();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setStoreNo(storeNo);
            row.setCatalogNo(menuNo);
            row.setCategoryNo(category.categoryNo());
            row.setName(category.name());
            row.setSortNo(category.sortNo());
            row.setEnabled(1);
            categories.insert(row);
            for (var item : category.items()) {
                // 一份餐牌里同一商品只能有一行带门店号（唯一键）；再出现时留空，读取只按草稿号
                insertItem(entityNo, placed.add(item.goodsNo()) ? storeNo : null, draft, category.categoryNo(), item);
            }
        }
    }

    @Override
    public List<Rule> rules(String entityNo, String menuNo) {
        String draft = draftNo(entityNo, menuNo);
        return DataScopeContext.executeWithoutScope(() -> schedules.selectList(
                Wrappers.<PrdCatalogSchedule>lambdaQuery().eq(PrdCatalogSchedule::getTenantNo, TENANT)
                        .eq(PrdCatalogSchedule::getEntityNo, entityNo)
                        .eq(PrdCatalogSchedule::getCatalogVersionNo, draft)
                        .orderByAsc(PrdCatalogSchedule::getId))).stream()
                .map(row -> new Rule(row.getScheduleNo(), row.getWeekday(), row.getLocalDate(),
                        row.getExceptionMode(), row.getStartTime(), row.getEndTime(), row.getEndDayOffset())).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replaceRules(String entityNo, String menuNo, List<Rule> rules) {
        String draft = draftNo(entityNo, menuNo);
        DataScopeContext.executeWithoutScope(() -> sql.deleteRules(entityNo, draft));
        for (var rule : rules) {
            var row = new PrdCatalogSchedule();
            row.setTenantNo(TENANT);
            row.setEntityNo(entityNo);
            row.setCatalogVersionNo(draft);
            row.setScheduleNo(rule.ruleNo());
            row.setScheduleType(rule.localDate() == null ? WEEKLY : EXCEPTION);
            row.setWeekday(rule.weekday());
            row.setLocalDate(rule.localDate());
            row.setExceptionMode(rule.mode());
            row.setStartTime(rule.startTime());
            row.setEndTime(rule.endTime());
            row.setEndDayOffset(rule.endDayOffset());
            schedules.insert(row);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void release(Head head, Release release) {
        DataScopeContext.executeWithoutScope(() -> {
            sql.deletePrevious(head.entityNo(), head.menuNo());
            return catalogs.update(null, Wrappers.<PrdStoreCatalog>lambdaUpdate()
                    .set(PrdStoreCatalog::getStage, StoreCatalogStages.PREVIOUS)
                    .eq(PrdStoreCatalog::getTenantNo, TENANT).eq(PrdStoreCatalog::getEntityNo, head.entityNo())
                    .eq(PrdStoreCatalog::getCatalogNo, head.menuNo()).eq(PrdStoreCatalog::getStage, PUBLISHED));
        });
        var row = new PrdStoreCatalog();
        row.setTenantNo(TENANT);
        row.setEntityNo(head.entityNo());
        row.setStoreNo(head.storeNo());
        row.setCatalogNo(head.menuNo());
        row.setCatalogVersionNo(release.releaseNo());
        row.setStage(PUBLISHED);
        row.setVersionNo(Math.toIntExact(release.sequence()));
        row.setPublishedAt(now());
        row.setEffectiveAt(release.effectiveAt());
        row.setName(head.name());
        row.setCatalogType(head.menuType());
        row.setTimezone(head.timezone());
        row.setValidFrom(head.validFrom());
        row.setValidTo(head.validTo());
        row.setPriority(head.priority());
        row.setExclusiveGroup(head.exclusiveGroup());
        row.setOrderSources(json.writeValueAsString(head.orderSources()));
        row.setFulfillments(json.writeValueAsString(head.fulfillments()));
        row.setStatus(StoreCatalogKinds.STATUS_ENABLED);
        row.setFrozenContent(release.content());
        row.setSnapshotHash(release.contentHash());
        catalogs.insert(row);
    }

    private void insertItem(String entityNo, String storeNo, String draft, String categoryNo, Item item) {
        String options = json.writeValueAsString(item.optionGroupNos());
        if (options.length() > OPTION_WIDTH) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var row = new PrdCatalogItem();
        row.setTenantNo(TENANT);
        row.setEntityNo(entityNo);
        row.setStoreNo(storeNo);
        row.setCatalogVersionNo(draft);
        row.setCatalogItemNo(item.itemNo());
        row.setCategoryNo(categoryNo);
        row.setGoodsNo(item.goodsNo());
        row.setSortNo(item.sortNo());
        row.setEnabled(item.enabled() ? 1 : 0);
        row.setSkuScope(item.skuScope());
        row.setOptionMode(item.optionMode());
        row.setOptionDimNos(options);
        items.insert(row);
        for (var sku : item.skus()) {
            var child = new PrdCatalogItemSku();
            child.setTenantNo(TENANT);
            child.setEntityNo(entityNo);
            child.setCatalogItemNo(item.itemNo());
            child.setSkuNo(sku.skuNo());
            child.setSelectionMode(sku.selected() ? EXPLICIT : PRICE_ONLY);
            child.setPrice(sku.price());
            child.setRecipeNo(sku.recipeNo());
            skus.insert(child);
        }
    }

    private Item item(PrdCatalogItem row, List<PrdCatalogItemSku> children) {
        return new Item(row.getCatalogItemNo(), row.getGoodsNo(), row.getSortNo(),
                Integer.valueOf(1).equals(row.getEnabled()), row.getSkuScope(), row.getOptionMode(),
                strings(row.getOptionDimNos()), children.stream().map(child -> new Sku(child.getSkuNo(),
                        EXPLICIT.equals(child.getSelectionMode()), child.getPrice(), child.getRecipeNo())).toList());
    }

    private Head head(PrdStoreCatalog row) {
        String status = DISABLED.equals(row.getStatus()) ? DISABLED : row.getPublishedAt() == null ? DRAFT : PUBLISHED;
        return new Head(row.getEntityNo(), row.getStoreNo(), row.getCatalogNo(), row.getName(), row.getCatalogType(),
                row.getTimezone(), row.getValidFrom(), row.getValidTo(), row.getPriority(), row.getExclusiveGroup(),
                status, strings(row.getOrderSources()), strings(row.getFulfillments()), row.getFrozenContent(),
                row.getVersion());
    }

    private String draftNo(String entityNo, String menuNo) {
        var row = DataScopeContext.executeWithoutScope(() -> catalogs.selectOne(drafts(entityNo)
                .select(PrdStoreCatalog::getCatalogVersionNo).eq(PrdStoreCatalog::getCatalogNo, menuNo)));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row.getCatalogVersionNo();
    }

    private static LambdaQueryWrapper<PrdStoreCatalog> drafts(String entityNo) {
        return Wrappers.<PrdStoreCatalog>lambdaQuery().eq(PrdStoreCatalog::getTenantNo, TENANT)
                .eq(PrdStoreCatalog::getEntityNo, entityNo).eq(PrdStoreCatalog::getStage, DRAFT)
                .isNotNull(PrdStoreCatalog::getCatalogType);
    }

    private List<String> strings(String stored) {
        return stored == null ? List.of() : List.of(json.readValue(stored, String[].class));
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
