package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.product.mapper.IndustryCatalogSqlMapper;
import ai.neargo.shop.product.mapper.SalesQuotaSqlMapper;
import ai.neargo.shop.product.mapper.StationRouteSqlMapper;
import ai.neargo.shop.product.mapper.StoreMenuSqlMapper;
import ai.neargo.shop.product.port.industry.BundlePortImpl;
import ai.neargo.shop.product.port.industry.IndustryGoodsPortImpl;
import ai.neargo.shop.product.port.industry.ModifierPortImpl;
import ai.neargo.shop.product.port.industry.OptionSpecPortImpl;
import ai.neargo.shop.product.port.industry.SalesQuotaPortImpl;
import ai.neargo.shop.product.port.industry.StationRoutePortImpl;
import ai.neargo.shop.product.port.industry.StoreMenuPortImpl;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemSkuMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogScheduleMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StockLockMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCatalogMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCategoryMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.BundleChoiceMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.BundleGroupMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecUsageMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.regex.Pattern;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;

/** 商品模块的真实端口实现加正式设计的表：餐饮测试经端口落到商品表，不用替身。 */
public final class ProductTables {
    /** 由正式 DDL 生成的测试建表，H2 与 MySQL 都能执行。 */
    private static final Path SCHEMA = Path.of("../../../backend/shop-app/src/test/resources/schema-product-test.sql");
    private static final String[] TABLES = {"prd_goods", "prd_spec_dim", "prd_spec_value", "prd_spec_usage",
        "prd_fulfillment_requirement", "prd_store_catalog", "prd_store_category", "prd_catalog_item",
        "prd_catalog_item_sku", "prd_catalog_schedule", "prd_sales_quota", "prd_stock_lock", "prd_bundle_group",
        "prd_bundle_choice"};

    private ProductTables() { }

    public static void create(JdbcTemplate sql) {
        String ddl;
        try {
            ddl = Files.readString(SCHEMA);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        for (String table : TABLES) {
            var statement = Pattern.compile("CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\\n\\);", Pattern.DOTALL)
                    .matcher(ddl);
            if (!statement.find()) {
                throw new IllegalStateException("Missing product table: " + table);
            }
            // 约束名带表名前缀，超过 MySQL 的 64 字上限；测试不看约束名
            sql.execute(statement.group().replace(";", "").replaceAll("CONSTRAINT \\w+ UNIQUE", "UNIQUE"));
        }
    }

    public static void goods(JdbcTemplate sql, String entity, String... numbers) {
        for (String number : numbers) {
            sql.update("INSERT INTO prd_goods(entity_no,goods_no) VALUES(?,?)", entity, number);
        }
    }

    /** 直接塞一个菜品，绕过命令。 */
    public static void dish(JdbcTemplate sql, String entity, String goods, String kind) {
        goods(sql, entity, goods);
        sql.update("UPDATE prd_goods SET industry_code='FNB',industry_ext=? WHERE goods_no=?",
                "{\"profileVersion\":0,\"profile\":{\"dishKind\":\"" + kind + "\",\"prepSeconds\":0,\"status\":\"DRAFT\","
                        + "\"presentation\":{\"displayName\":\"餐饮别名\"},"
                        + "\"measurementPolicy\":{\"unit\":\"EA\",\"mode\":\"COUNT\",\"scale\":0},\"configVersion\":1}}",
                goods);
    }

    public static void group(JdbcTemplate sql, String entity, String group, String name, int min, int max,
            String status) {
        sql.update("INSERT INTO prd_spec_dim(entity_no,dim_no,code,name,scope,usage_type,min_qty,max_qty,status,"
                + "selection_rules) VALUES(?,?,?,?,'MCH_OPTION','OPTION',?,?,?,'{\"rules\":{\"mutexSets\":[],\"requires\":[]}}')",
                entity, group, group, name, min, max, status);
    }

    public static void specItem(JdbcTemplate sql, String entity, String group, String item, String specValue,
            int defaultQty) {
        sql.update("INSERT INTO prd_spec_value(entity_no,dim_no,value_no,code,scope,aliases,min_qty,max_qty,"
                + "default_qty,sort) VALUES(?,?,?,?,'MCH_OPTION',?,0,1,?,0)",
                entity, group, item, item, "[\"SPEC_VALUE:" + specValue + "\"]", defaultQty);
    }

    public static void link(JdbcTemplate sql, String entity, String goods, String group, int sort) {
        sql.update("INSERT INTO prd_spec_usage(entity_no,scope_type,scope_ref,dim_no,usage_type,value_no,sort) "
                + "VALUES(?,'GOODS',?,?,'OPTION','',?)", entity, goods, group, sort);
    }

    /** 直接塞一个单项加料，绕过命令。 */
    public static void addon(JdbcTemplate sql, String entity, String number, String name, String status) {
        sql.update("INSERT INTO prd_spec_dim(entity_no,dim_no,code,name,scope,usage_type,status,selection_rules) "
                + "VALUES(?,?,?,?,'MCH_MODIFIER','MODIFIER',?,'{\"kind\":\"ADDON\"}')",
                entity, number, number, name, status);
    }

    /** 直接改规格头附加内容里的一项（套餐、加料的已发布版本与库存方式都在里面），绕过命令。 */
    public static void rule(JdbcTemplate sql, String number, String field, String value) {
        var json = new ObjectMapper();
        var rules = (tools.jackson.databind.node.ObjectNode) json.readTree(sql.queryForObject(
                "SELECT selection_rules FROM prd_spec_dim WHERE dim_no=?", String.class, number));
        sql.update("UPDATE prd_spec_dim SET selection_rules=? WHERE dim_no=?",
                json.writeValueAsString(rules.put(field, value)), number);
    }

    /** 直接塞一份餐牌草稿；status 取 DRAFT、PUBLISHED、DISABLED。 */
    public static void menu(JdbcTemplate sql, String entity, String store, String menu, String status) {
        sql.update("INSERT INTO prd_store_catalog(entity_no,store_no,catalog_no,catalog_version_no,stage,name,"
                + "catalog_type,timezone,priority,order_sources,fulfillments,status,published_at,frozen_content) "
                + "VALUES(?,?,?,?,'DRAFT','Menu','TIME','UTC',0,'[]','[]',?,?,?)", entity, store, menu, "D-" + menu,
                "DISABLED".equals(status) ? status : "ENABLED",
                "PUBLISHED".equals(status) ? LocalDateTime.of(2026, 10, 1, 0, 0) : null,
                "{\"configVersion\":0,\"contexts\":[],\"priceCurrencies\":{}}");
    }

    public static StoreMenuPort menus(SqlSessionTemplate template, ObjectMapper json) {
        return new StoreMenuPortImpl(mapper(template, StoreCatalogMapper.class),
                mapper(template, StoreCategoryMapper.class), mapper(template, CatalogItemMapper.class),
                mapper(template, CatalogItemSkuMapper.class), mapper(template, CatalogScheduleMapper.class),
                mapper(template, StoreMenuSqlMapper.class), json, transactions(template));
    }

    /** 直接塞一条没有时限的限量规则。 */
    public static void quota(JdbcTemplate sql, String entity, String store, String sku, String restriction,
            BigDecimal quantity) {
        sql.update("INSERT INTO prd_sales_quota(tenant_no,entity_no,restriction_no,store_no,sku_no,mode,quota_qty,"
                + "reserved_qty,consumed_qty,starts_at,status,reason) "
                + "VALUES('MAIN',?,?,?,?,'QUOTA',?,0,0,'2026-01-01 00:00:00','ACTIVE','test')",
                entity, restriction, store, sku, quantity);
    }

    public static SalesQuotaPort quotas(SqlSessionTemplate template) {
        return new SalesQuotaPortImpl(mapper(template, SalesQuotaMapper.class),
                mapper(template, StockLockMapper.class), mapper(template, SalesQuotaSqlMapper.class),
                transactions(template));
    }

    public static StationRoutePort routes(SqlSessionTemplate template) {
        return new StationRoutePortImpl(mapper(template, StationRouteSqlMapper.class), transactions(template));
    }

    public static OptionSpecPort options(SqlSessionTemplate template, ObjectMapper json) {
        return new OptionSpecPortImpl(mapper(template, SpecDimMapper.class), mapper(template, SpecValueMapper.class),
                mapper(template, SpecUsageMapper.class), mapper(template, IndustryCatalogSqlMapper.class), json,
                transactions(template));
    }

    public static IndustryGoodsPort goods(SqlSessionTemplate template, ObjectMapper json) {
        return new IndustryGoodsPortImpl(mapper(template, GoodsMapper.class),
                mapper(template, IndustryCatalogSqlMapper.class), json, transactions(template));
    }

    public static BundlePort bundles(SqlSessionTemplate template, ObjectMapper json) {
        return new BundlePortImpl(mapper(template, SpecDimMapper.class), mapper(template, BundleGroupMapper.class),
                mapper(template, BundleChoiceMapper.class), mapper(template, IndustryCatalogSqlMapper.class), json,
                transactions(template));
    }

    public static ModifierPort modifiers(SqlSessionTemplate template, ObjectMapper json) {
        return new ModifierPortImpl(mapper(template, SpecDimMapper.class), mapper(template, SpecValueMapper.class),
                mapper(template, IndustryCatalogSqlMapper.class), json, transactions(template));
    }

    /** 事务按数据源认，另建一个管理器也认得调用方开的那笔 */
    private static DataSourceTransactionManager transactions(SqlSessionTemplate template) {
        return new DataSourceTransactionManager(template.getConfiguration().getEnvironment().getDataSource());
    }

    static <T> T mapper(SqlSessionTemplate template, Class<T> type) {
        if (!template.getConfiguration().hasMapper(type)) {
            template.getConfiguration().addMapper(type);
        }
        return template.getMapper(type);
    }

    /** 开着事务注解：端口的写方法要求调用方已经在商品事务里，漏开会当场报错。 */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    public static class Ports {
        @Bean OptionSpecPort optionSpecPort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template,
                ObjectMapper json) {
            return options(template, json);
        }

        @Bean IndustryGoodsPort industryGoodsPort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template,
                ObjectMapper json) {
            return goods(template, json);
        }

        @Bean StationRoutePort stationRoutePort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            return routes(template);
        }

        @Bean StoreMenuPort storeMenuPort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template,
                ObjectMapper json) {
            return menus(template, json);
        }

        @Bean SalesQuotaPort salesQuotaPort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            return quotas(template);
        }

        @Bean BundlePort bundlePort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template,
                ObjectMapper json) {
            return bundles(template, json);
        }

        @Bean ModifierPort modifierPort(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template,
                ObjectMapper json) {
            return modifiers(template, json);
        }

        @Bean DishProfiles dishProfiles(IndustryGoodsPort goods, ObjectMapper json) {
            return new DishProfiles(goods, json);
        }
    }
}
