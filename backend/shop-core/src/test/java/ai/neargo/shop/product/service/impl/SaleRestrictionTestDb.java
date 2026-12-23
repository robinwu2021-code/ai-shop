package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StockLockMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 内存库里只有规则表与占用表，建表语句取自按设计 DDL 生成的测试脚本；不起 Spring 上下文。 */
final class SaleRestrictionTestDb {

    final JdbcTemplate jdbc;
    final SalesQuotaMapper rules;
    final StockLockMapper claims;

    SaleRestrictionTestDb() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:sale-restriction-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        String script = Files.readString(Path.of("../shop-app/src/test/resources/schema-product-test.sql"));
        for (String table : new String[] {"prd_sales_quota", "prd_stock_lock"}) {
            var create = Pattern.compile("CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\\n\\);", Pattern.DOTALL)
                    .matcher(script);
            if (!create.find()) {
                throw new IllegalStateException(table);
            }
            jdbc.execute(create.group());
        }
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        // 加 Mapper 之前设：全局配置只认第一次
        GlobalConfigUtils.setGlobalConfig(config,
                GlobalConfigUtils.defaults().setBanner(false).setMetaObjectHandler(new AuditMetaObjectHandler()));
        config.addMapper(SalesQuotaMapper.class);
        config.addMapper(StockLockMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());
        rules = session.getMapper(SalesQuotaMapper.class);
        claims = session.getMapper(StockLockMapper.class);
    }

    int sold(String sku) {
        return jdbc.queryForObject("SELECT CAST(SUM(consumed_qty) AS INT) FROM prd_sales_quota WHERE sku_no = ?",
                Integer.class, sku);
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
