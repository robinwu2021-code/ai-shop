package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.service.impl.SaleRestrictionBook;
import ai.neargo.shop.product.service.impl.SaleRestrictionServiceImpl;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Line;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Sale;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StockLockMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 零售 G04（TDD-限量与临时停售 AC4、AC8、AC10）：内存库验不了的三件事 —— 多个连接抢同一件限量商品不超卖、
 * 下单回滚时占用一起退、生效唯一键在 MySQL 的生成列上真的挡得住。每个用例用自己的 SKU，互不影响。
 */
class SaleRestrictionMysqlTest {

    private static JdbcTemplate root;
    private static String schema;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static SaleRestrictionBook book;
    private static SaleRestrictionServiceImpl settings;

    @BeforeAll
    static void buildDatabaseFromModuleMigrations() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "trade_fw_restrict_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config,
                GlobalConfigUtils.defaults().setBanner(false).setMetaObjectHandler(new AuditMetaObjectHandler()));
        config.addMapper(SalesQuotaMapper.class);
        config.addMapper(StockLockMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());
        var rules = session.getMapper(SalesQuotaMapper.class);
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        book = new SaleRestrictionBook(rules, session.getMapper(StockLockMapper.class));
        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            String sku = a.<List<String>>getArgument(0).getFirst();
            return Map.of(sku, new SkuSnapshot(sku, "G", "E1", "拿铁", null, null, "NORMAL", null, 100, 9, true, List.of(),
                    null, null, null, null, null, "S1"));
        });
        settings = new SaleRestrictionServiceImpl(rules, goods);
    }

    @AfterAll
    static void dropDatabase() {
        if (root != null) {
            root.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }

    private static Sale sale(String order, Line... lines) {
        return Sale.enforced("E1", "S1", order, List.of(lines));
    }

    /** 同时放行，各在自己的连接与事务里跑；返回成功了几个，其余必须是「限量不够」 */
    private static int race(List<Sale> sales) throws Exception {
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(sales.size())) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Sale sale : sales) {
                Callable<Boolean> buy = () -> {
                    go.await();
                    try {
                        tx.executeWithoutResult(s -> {
                            // 先读一次，把可重复读的快照定在别人提交之前，和真实下单一样
                            db.queryForObject("SELECT COUNT(*) FROM prd_stock_lock", Integer.class);
                            book.sell(sale);
                        });
                        return true;
                    } catch (BizException e) {
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.GOODS_SALE_LIMIT_SHORT);
                        return false;
                    }
                };
                results.add(pool.submit(buy));
            }
            go.countDown();
            int won = 0;
            for (var result : results) {
                won += result.get(60, TimeUnit.SECONDS) ? 1 : 0;
            }
            return won;
        }
    }

    private static int sold(String sku) {
        return db.queryForObject("SELECT CAST(consumed_qty AS SIGNED) FROM prd_sales_quota WHERE sku_no = ?", Integer.class, sku);
    }

    @Test
    @DisplayName("★★ 十个连接抢五件：恰好五个成功，占用与已卖对得上")
    void limitIsNeverOversold() throws Exception {
        settings.limit("E1", "S1", "RACE", 5, null, null);
        var sales = new ArrayList<Sale>();
        for (int i = 0; i < 10; i++) {
            sales.add(sale("R" + i, new Line("RACE", "拿铁", 1)));
        }
        assertThat(race(sales)).isEqualTo(5);
        assertThat(sold("RACE")).isEqualTo(5);
        assertThat(db.queryForObject("SELECT SUM(qty) FROM prd_stock_lock WHERE sku_no = 'RACE'", Integer.class)).isEqualTo(5);
    }

    @Test
    @DisplayName("★★ 两件商品的行序相反，不会死锁")
    void oppositeLineOrderDoesNotDeadlock() throws Exception {
        settings.limit("E1", "S1", "X1", 100, null, null);
        settings.limit("E1", "S1", "X2", 100, null, null);
        var one = new Line("X1", "a", 1);
        var two = new Line("X2", "b", 1);
        var sales = new ArrayList<Sale>();
        for (int i = 0; i < 10; i++) {
            sales.add(i % 2 == 0 ? sale("D" + i, one, two) : sale("D" + i, two, one));
        }
        assertThat(race(sales)).isEqualTo(10);
        assertThat(List.of(sold("X1"), sold("X2"))).containsExactly(10, 10);
    }

    @Test
    @DisplayName("★★ 下单后面的步骤失败，占用跟着回滚")
    void rollbackGivesTheLimitBack() {
        settings.limit("E1", "S1", "BACK", 5, null, null);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            book.sell(sale("B1", new Line("BACK", "拿铁", 2)));
            throw new IllegalStateException("锁库存失败");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(sold("BACK")).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM prd_stock_lock WHERE sku_no = 'BACK'", Integer.class)).isZero();
    }

    @Test
    @DisplayName("★★ 同店同商品同一天只能有一条在生效；解除过的不占")
    void oneActiveRulePerDay() {
        settings.limit("E1", "S1", "UK", 5, null, null);
        settings.unlimit("E1", "S1", "UK", null);
        settings.limit("E1", "S1", "UK", 6, null, null);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM prd_sales_quota WHERE sku_no = 'UK'", Integer.class)).isEqualTo(2);
        assertThatThrownBy(() -> db.update("INSERT INTO prd_sales_quota (tenant_no, entity_no, restriction_no, store_no,"
                + " sku_no, mode, business_date, starts_at, quota_qty, reserved_qty, consumed_qty, status, reason)"
                + " SELECT tenant_no, entity_no, 'SRL-DUP', store_no, sku_no, mode, business_date, starts_at, 9, 0, 0, status, ''"
                + " FROM prd_sales_quota WHERE sku_no = 'UK' AND status = 'ACTIVE'")).isInstanceOf(DuplicateKeyException.class);
    }
}
