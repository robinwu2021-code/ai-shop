package ai.neargo.shop.invbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.StockAtRow;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invbridge.port.PresaleArrivals;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.product.legacy.LegacyStockMappers.StoreStockSyncMapper;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.policy.SellRules;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.product.service.StockSyncService;
import ai.neargo.shop.product.service.impl.StockSyncServiceImpl;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.InventoryProductPort.GoodsFact;
import ai.neargo.shop.spi.product.InventoryProductPort.SkuFact;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.CatalogMappers.SellableRuleMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/**
 * 正式库没有 {@code prd_store_stock_sync}（X35）、{@code prd_stock_sync_operation}（X38）：
 * 写回关着时，库存总览、同步页、规则、每晚兜底、单品对账都不能去碰它们。
 */
class StockSyncTableAbsentTest {

    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final InvManagedService managed = mock(InvManagedService.class);
    private final InventoryProductPort products = mock(InventoryProductPort.class);
    private final InventoryClient.Session service = mock(InventoryClient.Session.class);
    private final StockFacts facts = StockFactsTest.facts(service, false);
    private SqlSessionTemplate session;
    private StockSyncService sync;
    private InventoryWritebackService writeback;
    private StockSyncAppService app;
    private StockReconcileService reconcile;
    private DriverManagerDataSource source;

    @BeforeEach
    void setUp() throws Exception {
        source = new DriverManagerDataSource("jdbc:h2:mem:no-sync-table-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        String script = Files.readString(Path.of("src/test/resources/schema-product-test.sql"));
        for (String table : List.of("prd_store_sku", "prd_sku", "prd_sellable_rule")) {
            var create = Pattern.compile("CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\\n\\);", Pattern.DOTALL)
                    .matcher(script);
            assertThat(create.find()).as(table).isTrue();
            jdbc.execute(create.group());
        }
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config,
                GlobalConfigUtils.defaults().setBanner(false).setMetaObjectHandler(new AuditMetaObjectHandler()));
        List.of(StoreSkuSqlMapper.class, SkuMapper.class, SellableRuleMapper.class, StoreStockSyncMapper.class)
                .forEach(config::addMapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        session = new SqlSessionTemplate(factory.getObject());

        jdbc.update("INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,price) VALUES('K','G','E','CN',1)");
        jdbc.update("INSERT INTO prd_store_sku(entity_no,store_no,sku_no,market,sellable_qty,locked_qty)"
                + " VALUES('E','S','K','CN',10,2)");
        when(merchants.storeNos("E")).thenReturn(List.of("S"));
        var goods = new GoodsFact(1L, "G", "E", "S", null, null, null, true, null);
        var sku = new SkuFact(1L, "K", "G", "E", null, "件", 0);
        when(products.skus(any(), anyCollection())).thenReturn(List.of(sku));
        when(products.skusOfGoods(anyCollection())).thenReturn(List.of(sku));
        when(products.goodsOf("E", "G")).thenReturn(goods);
        when(products.goodsOfBatch(any(), anyCollection())).thenReturn(Map.of("G", goods));
        when(products.isManaged("E", "G")).thenReturn(true);
        when(managed.managedSkus(any())).thenReturn(Set.of("K"));
        var managedGoods = new PrdGoods();
        managedGoods.setGoodsNo("G");
        when(managed.managedGoods("E")).thenReturn(List.of(managedGoods));
        when(service.stockAt("S", List.of("K"))).thenReturn(List.of(new StockAtRow("K", 20, 5, 0, 15, 1)));

        sync = sync(false);
        reconcile = reconcile(facts);
        writeback = new InventoryWritebackService(sync, managed, products, facts, merchants, reconcile,
                new StaticListableBeanFactory().getBeanProvider(PresaleArrivals.class));
        app = new StockSyncAppService(sync, managed, facts, merchants, writeback);
    }

    private StockReconcileService reconcile(StockFacts facts) {
        return new StockReconcileService(source, sync, managed, facts, merchants, new ObjectMapper(),
                mock(DocumentNumberCoordinator.class));
    }

    private StockSyncService sync(boolean on) {
        return new StockSyncServiceImpl(session.getMapper(SellableRuleMapper.class),
                session.getMapper(StoreStockSyncMapper.class), null, session.getMapper(StoreSkuSqlMapper.class),
                session.getMapper(SkuMapper.class), merchants, null, null, null, on);
    }

    @Test
    @DisplayName("★★★ 库存总览（单件与批量）：照常给数，同步显示没开")
    void overviewStillAnswers() {
        assertThatThrownBy(() -> sync(true).enabled("S")).as("这个库里确实没有同步表")
                .hasMessageContaining("prd_store_stock_sync");
        var query = new InventoryOverviewQuery(products, managed, facts, sync, merchants);

        assertThat(query.batch("E", "S", List.of("K"))).singleElement().satisfies(this::answered);
        answered(query.get("E", "S", "K"));
    }

    private void answered(InventoryOverviewQuery.Overview row) {
        assertThat(row.onHand()).isEqualTo(20);
        assertThat(row.onlineSellable()).isEqualTo(8);
        assertThat(row.syncEnabled()).isFalse();
    }

    @Test
    @DisplayName("★★★ 同步页：显示没对齐；关着再关照样成；打开、期初对齐一律拒")
    void syncPageIsReadableAndRefusesToStart() {
        assertThat(app.state("S").state()).isEqualTo("NOT_ALIGNED");
        assertThat(app.setEnabled("E", "S", false, "U").enabled()).isFalse();
        forbidden(() -> app.setEnabled("E", "S", true, "U"));
        forbidden(() -> app.confirmAlignment("E", "S", PrdStoreStockSync.ALIGN_COUNT, "U"));
        forbidden(() -> app.requireAlignment("E", PrdStoreStockSync.ALIGN_COUNT));
        forbidden(() -> sync.markAligned("E", "S", PrdStoreStockSync.ALIGN_COUNT, "U"));
    }

    private static void forbidden(Runnable call) {
        rejected(ErrorCode.FORBIDDEN, call);
    }

    private static void rejected(ErrorCode code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("★★★ 单品对账：记录是空的，单笔查不到，发起对账拒；自动写回当没写")
    void reconcileNeverTouchesTheOperationTable() {
        assertThatThrownBy(() -> reconcile(StockFactsTest.facts(service, true)).records("E", "S", null, 0, 50))
                .as("这个库里确实没有对账表").hasMessageContaining("prd_stock_sync_operation");

        assertThat(reconcile.records("E", "S", null, 0, 50)).isEmpty();
        assertThat(reconcile.records("E", "S", "K", 0, 50)).isEmpty();
        rejected(ErrorCode.NOT_FOUND, () -> reconcile.result("E", "S", "OP-1"));
        forbidden(() -> reconcile.reconcile("E", "S", "K", "MANUAL", "OP-1"));
        assertThat(writeback.syncOne("E", "S", "K", "EV")).isNull();
    }

    @Test
    @DisplayName("★★ 线上可售规则照存；每晚兜底跑成，一家店都不算")
    void rulesAreSavedAndTheNightlySweepSucceeds() {
        app.saveRule("E", "S", SellRules.SCOPE_STORE, "S", SellRules.CAP, 5, "U");
        assertThat(app.rules("S")).singleElement().extracting(StockSyncAppService.RuleRow::param).isEqualTo(5);

        var swept = new StockSyncSweepJob(writeback, sync, mock(JobSupport.class)).run(null);
        assertThat(swept.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(swept.detail()).isEqualTo("stores=0 skus=0 failed=0");
        assertThat(sync.enabledEntities()).isEmpty();
        assertThat(writeback.onFeedDocument("E", "EV", List.of("K"))).isZero();
    }
}
