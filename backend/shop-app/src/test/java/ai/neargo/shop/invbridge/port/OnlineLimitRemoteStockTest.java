package ai.neargo.shop.invbridge.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.invbridge.InventoryWritebackService;
import ai.neargo.shop.invbridge.StockFacts;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.product.service.StockSyncService;
import ai.neargo.shop.product.service.impl.PresaleStockServiceImpl;
import ai.neargo.shop.product.service.impl.StockSyncServiceImpl;
import ai.neargo.shop.product.legacy.LegacyStockMappers.StoreStockSyncMapper;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
import ai.neargo.shop.spi.product.OriginalStockReturnPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import ai.neargo.shop.trade.order.service.create.OrderStockAllocator;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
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
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 库存以进销存服务为准时，线上单受「线上放多少」限制（TDD-进销存为准时线上额度拦单）。
 * 门店交易库这一侧是真的（内存库 + 事务），进销存服务是替身。
 */
class OnlineLimitRemoteStockTest {

    private JdbcTemplate jdbc;
    private TransactionTemplate order;
    private InventoryReservationClient service;
    private InventoryClient client;
    private StockSyncService sync;
    private MerchantQueryPort merchants;
    private StoreStockSyncMapper switches;
    private InvManagedPort managed;
    private StockFacts facts;
    private StockPort local;
    private StockPort port;
    /** 门店同步表（正式库没有）在这个库里也没有 */
    private OnlineQuotaPort quotaWithoutSyncTable;
    private PresaleStockService presale;
    private PresaleArrivals arrivals;

    @BeforeEach
    void setUp() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:online-limit-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        String script = Files.readString(Path.of("src/test/resources/schema-product-test.sql"));
        for (String table : new String[] {"prd_store_sku", "prd_sku", "prd_stock_lock", "prd_goods"}) {
            var create = Pattern.compile("CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\\n\\);", Pattern.DOTALL)
                    .matcher(script);
            assertThat(create.find()).as(table).isTrue();
            jdbc.execute(create.group());
        }
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config,
                GlobalConfigUtils.defaults().setBanner(false).setMetaObjectHandler(new AuditMetaObjectHandler()));
        List.of(GoodsMapper.class, SkuMapper.class, SkuSqlMapper.class, StoreSkuSqlMapper.class, StockLockSqlMapper.class,
                        StoreStockSyncMapper.class)
                .forEach(config::addMapper);
        var plugins = new MybatisPlusInterceptor();
        plugins.addInnerInterceptor(new OptimisticLockerInnerInterceptor());   // 与生产一致：锁行按版本更新
        config.addInterceptor(plugins);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());
        var stores = session.getMapper(StoreSkuSqlMapper.class);
        var locks = session.getMapper(StockLockSqlMapper.class);

        var manager = new DataSourceTransactionManager(source);
        order = new TransactionTemplate(manager);
        var beans = new StaticListableBeanFactory(Map.of(ModuleDataSources.PRODUCT_TX_MANAGER, manager));
        var transactions = new TransactionInterceptor();
        transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        transactions.setBeanFactory(beans);
        transactions.afterPropertiesSet();

        local = proxied(new StockPortImpl(session.getMapper(SkuSqlMapper.class), locks, stores, null),
                transactions);
        merchants = mock(MerchantQueryPort.class);
        when(merchants.storeNos("M")).thenReturn(List.of("S"));
        switches = mock(StoreStockSyncMapper.class);
        enabled(1);
        sync = proxied(new StockSyncServiceImpl(null, switches, null, stores, session.getMapper(SkuMapper.class),
                merchants, null, locks, local, true), transactions);
        managed = mock(InvManagedPort.class);
        when(managed.managedSkus(anyCollection())).thenAnswer(i -> Set.copyOf(i.getArgument(0)));
        facts = mock(StockFacts.class);
        when(facts.writebackAllowed("M")).thenReturn(true);
        var quota = new OnlineQuotaPortImpl(sync, managed, mock(InventoryWritebackService.class), merchants, facts);
        quotaWithoutSyncTable = new OnlineQuotaPortImpl(new StockSyncServiceImpl(null,
                session.getMapper(StoreStockSyncMapper.class), null, stores, session.getMapper(SkuMapper.class),
                merchants, null, locks, local, true), managed, mock(InventoryWritebackService.class), merchants, facts);

        service = mock(InventoryReservationClient.class);
        client = mock(InventoryClient.class);
        when(client.reservations()).thenReturn(service);
        var products = mock(InventoryProductPort.class);
        when(products.entityOfSkus(anyCollection())).thenReturn(Map.of("A", "M", "B", "M"));
        presale = proxied(new PresaleStockServiceImpl(session.getMapper(SkuSqlMapper.class), locks,
                session.getMapper(GoodsMapper.class)), transactions);
        arrivals = new PresaleArrivals(client, presale, products, null, mock(StoreLocations.class));
        var afterSales = mock(AfterSaleMapper.class);
        var afterSale = new OrdAfterSale();
        afterSale.setEntityNo("M");
        afterSale.setPayGroupNo("O1");
        when(afterSales.selectList(any())).thenReturn(List.of(afterSale));
        port = proxied(new RemoteInventoryStockPort(client, products, afterSales, null,
                mock(OutboxEventBus.class), new StaticListableBeanFactory().getBeanProvider(OriginalStockReturnPort.class),
                local, new StaticListableBeanFactory(Map.of("quota", quota)).getBeanProvider(OnlineQuotaPort.class),
                presale, arrivals, mock(StoreLocations.class)),
                transactions);
        jdbc.update("INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,price) VALUES('A','G','M','CN',1),('B','G','M','CN',1)");
        jdbc.update("INSERT INTO prd_goods(goods_no,entity_no,store_no) VALUES('G','M','S')");
        row("S", "A", 4);
        row("S", "B", 4);
    }

    @Test
    @DisplayName("★★★ 线上单超过线上额度：拒，不去服务占货")
    void onlineOrderCannotExceedTheLimit() {
        assertThatThrownBy(() -> port.lockOnline("O1", List.of(need("A", 5)))).isInstanceOf(StockPort.ShortageException.class);
        verify(service, never()).reserve(anyString(), anyString(), anyString(), any());
        assertThat(left("A")).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prd_stock_lock", Integer.class)).isZero();
    }

    @Test
    @DisplayName("★★★ 卖一件少一件：占过的额度下一单不能再用，付清后也不回来")
    void soldQuantityUsesUpTheLimit() {
        port.lockOnline("O1", List.of(need("A", 3)));
        verify(service).reserve(anyString(), anyString(), anyString(), any());
        assertThat(jdbc.queryForMap("SELECT lock_type,entity_no,store_no,status FROM prd_stock_lock"))
                .containsEntry("lock_type", "SELLABLE").containsEntry("entity_no", "M").containsEntry("store_no", "S")
                .containsEntry("status", "LOCKED");
        assertThatThrownBy(() -> port.lockOnline("O2", List.of(need("A", 2)))).isInstanceOf(StockPort.ShortageException.class);
        port.confirm("O1");
        assertThat(left("A")).isEqualTo(1);
        port.release("O1");
        assertThat(left("A")).isEqualTo(1);
    }

    @Test
    @DisplayName("★★★ 没付款就取消：额度还回去，重复取消只还一次")
    void cancellingGivesTheLimitBackOnce() {
        port.lockOnline("O1", List.of(need("A", 3)));
        port.release("O1");
        port.release("O1");
        assertThat(left("A")).isEqualTo(4);
        port.lockOnline("O2", List.of(need("A", 3)));
        port.release("O2", List.of(need("A", 3)));
        assertThat(left("A")).isEqualTo(4);
    }

    @Test
    @DisplayName("★★★ 柜台单不受线上额度限制，也不占它")
    void counterOrdersIgnoreTheLimit() {
        port.lock("C1", List.of(need("A", 9)));
        verify(service).reserve(anyString(), anyString(), anyString(), any());
        assertThat(left("A")).isEqualTo(4);
    }

    @Test
    @DisplayName("★★★ 服务上没货：占的额度一起退回，同一单号去掉赠品重试能成，外层下单事务照常提交")
    void shortageAtTheServiceRollsTheHoldBack() {
        doThrow(InventoryException.of(InventoryError.STOCK_SHORT)).doReturn(null)
                .when(service).reserve(anyString(), anyString(), anyString(), any());
        var allocator = new OrderStockAllocator(port);
        boolean gifts = Boolean.TRUE.equals(order.execute(tx ->
                allocator.reserve("O1", List.of(need("A", 3)), List.of(need("A", 2)))));
        assertThat(gifts).isFalse();
        assertThat(left("A")).isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 几件里有一件额度不够：一件都不占，赠品超了额度就只卖付费的")
    void partialShortageHoldsNothing() {
        var allocator = new OrderStockAllocator(port);
        order.executeWithoutResult(tx -> assertThat(allocator.reserve("O1", List.of(need("A", 1), need("B", 5)),
                List.of(need("A", 1), need("B", 4)))).isFalse());
        assertThat(left("A")).isEqualTo(3);
        assertThat(left("B")).isZero();
    }

    @Test
    @DisplayName("★★★ 以平台库存为准：线上入口同样整单同进退，去掉赠品重试时上一次占的已退回")
    void platformStockKeepsAllOrNothingThroughTheOnlineEntry() {
        var allocator = new OrderStockAllocator(local);
        order.executeWithoutResult(tx -> assertThat(allocator.reserve("O1", List.of(need("A", 1), need("B", 5)),
                List.of(need("A", 1), need("B", 4)))).isFalse());
        assertThat(left("A")).isEqualTo(3);
        assertThat(left("B")).isZero();
    }

    @Test
    @DisplayName("★★ 没开同步、不归进销存管、没开写回：都不受限")
    void stockThatIsNotSyncedIsNotLimited() {
        enabled(0);
        port.lockOnline("O1", List.of(need("A", 9)));
        enabled(1);
        when(managed.managedSkus(anyCollection())).thenReturn(Set.of());
        port.lockOnline("O2", List.of(need("A", 9)));
        when(managed.managedSkus(anyCollection())).thenReturn(Set.of("A"));
        when(facts.writebackAllowed("M")).thenReturn(false);
        port.lockOnline("O3", List.of(need("A", 9)));
        assertThat(left("A")).isEqualTo(4);
    }

    @Test
    @DisplayName("★★★ 没开写回时改门店库存：不读同步表（正式库没有这张表），交回调用方去库存服务盘点")
    void quotaDoesNotNeedTheSyncTableWhenWritebackIsOff() {
        assertThatThrownBy(() -> jdbc.queryForList("SELECT 1 FROM prd_store_stock_sync"))
                .hasMessageContaining("prd_store_stock_sync");
        when(facts.writebackAllowed("M")).thenReturn(false);
        assertThat(quotaWithoutSyncTable.setOnlineQuota("M", "S", "G", "A", 7)).isFalse();
        assertThat(quotaWithoutSyncTable.left("M", "S", "A")).isNull();
        quotaWithoutSyncTable.hold("O1", "M", List.of(need("A", 9)));
        assertThat(left("A")).isEqualTo(4);
    }

    @Test
    @DisplayName("★★ 主体级库存：单店按主体池占；多店的写回不维护它，不拿它拦")
    void entityPoolIsLimitedOnlyForASingleStore() {
        jdbc.update("UPDATE prd_store_sku SET store_no='' WHERE sku_no='A'");
        port.lockOnline("O1", List.of(need("A", 3)));
        assertThat(left("A")).isEqualTo(1);
        when(merchants.storeNos("M")).thenReturn(List.of("S", "S2"));
        port.lockOnline("O2", List.of(need("A", 9)));
        assertThat(left("A")).isEqualTo(1);
    }

    @Test
    @DisplayName("★★ 加购看到的件数：线上取额度与服务可用里小的；柜台只看服务")
    void sellableOnlineIsTheSmallerOne() {
        var owner = mock(InventoryClient.Session.class);
        when(client.owner(anyString(), any(), anyString())).thenReturn(owner);
        when(owner.stockAt(any(), any())).thenReturn(List.of(new InventoryHostApi.StockAtRow("A", 10, 0, 0, 10, 1)));
        assertThat(port.sellableOnline("A", "S")).isEqualTo(4);
        assertThat(port.sellable("A", "S")).isEqualTo(10);
        when(owner.stockAt(any(), any())).thenReturn(List.of(new InventoryHostApi.StockAtRow("A", 2, 0, 0, 2, 1)));
        assertThat(port.sellableOnline("A", "S")).isEqualTo(2);
        when(owner.stockAt(any(), any())).thenReturn(List.of());
        assertThat(port.sellableOnline("A", "S")).isZero();
    }

    // ------------------------------------------------------------------ 预售（TDD-进销存为准时预售先入库再出库）

    @Test
    @DisplayName("★★★ 没现货：占预售额度，不去服务占货；没付款取消，额度还回去")
    void presaleTakesTheQuotaAndReservesNothing() {
        presaleOf("A", 5, 0);
        port.lockOnline("O1", List.of(need("A", 3)));
        verify(service, never()).reserve(anyString(), anyString(), anyString(), any());
        assertThat(sold("A")).isEqualTo(3);
        assertThat(left("A")).isEqualTo(4);
        assertThatThrownBy(() -> port.lockOnline("O2", List.of(need("A", 3)))).isInstanceOf(StockPort.ShortageException.class);
        port.release("O1");
        assertThat(sold("A")).isZero();
    }

    @Test
    @DisplayName("★★ 现货够就走现货，不动预售额度；同一单里别的现货照常占")
    void stockGoesFirst() {
        presaleOf("A", 5, 4);
        port.lockOnline("O1", List.of(need("A", 3)));
        assertThat(sold("A")).isZero();
        assertThat(reserved()).containsExactly("O1:A=3");
        available("A", 0);
        port.lockOnline("O2", List.of(need("A", 2), need("B", 1)));
        assertThat(sold("A")).isEqualTo(2);
        assertThat(reserved()).containsExactly("O1:A=3", "O2:B=1");
    }

    @Test
    @DisplayName("★★★ 货入库：先下单的先占，占不到就停，后下单的不越过；没入库不能发货")
    void arrivedGoodsGoToTheEarliestOrder() {
        presaleOf("A", 9, 0);
        port.lockOnline("O1", List.of(needFor("SUB1", "A", 3)));
        port.lockOnline("O2", List.of(needFor("SUB2", "A", 1)));
        port.lockOnline("O3", List.of(needFor("SUB3", "A", 1)));
        port.confirm("O1", 2);
        port.confirm("O2", 2);
        assertThat(port.awaitingArrival("SUB1")).isTrue();
        assertThatThrownBy(() -> {
            doThrow(InventoryException.of(InventoryError.STOCK_SHORT)).when(service).reserve(anyString(), anyString(), anyString(), any());
            port.issue("SUB1");
        }).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRESALE_NOT_ARRIVED));

        clearInvocations(service);
        arrivals.fill(List.of("A"));   // 到了 1 件，不够第一单的 3 件
        assertThat(reserved()).containsExactly(ref("SUB1", "A") + ":A=3");
        assertThat(port.awaitingArrival("SUB2")).isTrue();

        doReturn(null).when(service).reserve(anyString(), anyString(), anyString(), any());
        clearInvocations(service);
        arrivals.fill(List.of("A"));
        arrivals.fill(List.of("A"));
        assertThat(reserved()).as("没付款的 O3 不占；重复触发不再占")
                .containsExactly(ref("SUB1", "A") + ":A=3", ref("SUB2", "A") + ":A=1");
        verify(service).allocatePaidByRef(anyString(), eq(ref("SUB1", "A")));
        assertThat(port.awaitingArrival("SUB1")).isFalse();
        port.issue("SUB1");
        verify(service).issueByFulfillment(anyString(), eq("SUB1"));
    }

    @Test
    @DisplayName("★★★ 货到了还没占上的空当：线上现货要扣掉欠预售单的，服务不可用就停下等重来")
    void owedGoodsAreNotSoldAgain() {
        presaleOf("A", 3, 0);
        port.lockOnline("O1", List.of(needFor("SUB1", "A", 3)));
        port.confirm("O1", 2);
        available("A", 4);
        assertThat(port.sellableOnline("A", "S")).isEqualTo(1);
        assertThatThrownBy(() -> port.lockOnline("O2", List.of(needFor("SUB2", "A", 2))))
                .isInstanceOf(StockPort.ShortageException.class);
        port.lockOnline("O3", List.of(needFor("SUB3", "A", 1)));
        doThrow(InventoryException.of(InventoryError.UNAVAILABLE)).when(service).reserve(anyString(), anyString(), anyString(), any());
        assertThatThrownBy(() -> arrivals.fill(List.of("A"))).isInstanceOf(BizException.class);
        assertThat(port.awaitingArrival("SUB1")).isTrue();
    }

    @Test
    @DisplayName("★★★ 退款：入库前退额度（分几次退不多退），入库后退服务上的占用，不再退额度")
    void refundReturnsWhatWasTaken() {
        presaleOf("A", 9, 0);
        port.lockOnline("O1", List.of(needFor("SUB1", "A", 3), needFor("SUB1", "B", 2)));
        port.confirm("O1", 2);
        port.releaseAllocatedTo("SUB1", "O1", List.of(new SkuQty("A", 1), new SkuQty("B", 1)));
        port.releaseAllocatedTo("SUB1", "O1", List.of(new SkuQty("A", 1), new SkuQty("B", 1)));
        assertThat(sold("A")).isEqualTo(2);
        verify(service, times(2)).releaseAllocatedTo("M", "SYSTEM:order", "O1", releaseTo("SUB1", "B", 1));

        arrivals.fill(List.of("A"));
        assertThat(reserved()).contains(ref("SUB1", "A") + ":A=2");
        port.releaseAllocatedTo("SUB1", "O1", List.of(new SkuQty("A", 2)));
        verify(service).releaseAllocatedTo("M", "SYSTEM:order", ref("SUB1", "A"), releaseTo("SUB1", "A", 1));
        assertThat(sold("A")).isEqualTo(2);

        port.lockOnline("O2", List.of(needFor("SUB2", "A", 4)));
        port.confirm("O2", 2);
        port.releaseAllocated("SUB2");
        port.releaseAllocated("SUB2");
        assertThat(sold("A")).isEqualTo(2);
        assertThat(port.awaitingArrival("SUB2")).isFalse();
    }

    @Test
    @DisplayName("★★ 发货后退货：现货与预售各按自己的占用单号收，最后一份沿用原收货单号")
    void returnsFollowTheOriginalReservation() {
        presaleOf("A", 9, 0);
        port.lockOnline("O1", List.of(needFor("SUB1", "A", 1), needFor("SUB1", "B", 1)));
        port.confirm("O1", 2);
        arrivals.fill(List.of("A"));
        port.receiveReturn("RR-AS", "AS", "O1", "SUB1", List.of(
                new StockPort.ReturnLine("A", 1, StockPort.ReturnQuality.SALEABLE),
                new StockPort.ReturnLine("B", 1, StockPort.ReturnQuality.SALEABLE)));
        var sent = ArgumentCaptor.forClass(InventoryStockApi.ReturnReceipt.class);
        verify(service, times(2)).receiveReturn(eq("M"), anyString(), anyString(), sent.capture());
        assertThat(sent.getAllValues()).extracting(r -> r.originalRef() + ":" + r.lines().getFirst().itemRef())
                .containsExactlyInAnyOrder("O1:B", ref("SUB1", "A") + ":A");
        assertThat(sent.getAllValues().getFirst().receiptNo()).isNotEqualTo("RR-AS").hasSizeLessThanOrEqualTo(64);
        assertThat(sent.getAllValues().getLast().receiptNo()).isEqualTo("RR-AS");
    }

    @Test
    @DisplayName("★★ 用不了预售的：过了截单、不是商品所属门店、入库没人通知的店")
    void presaleNeedsAStoreThatHearsAboutArrivals() {
        presaleOf("A", 5, 0);
        assertThat(port.sellableOnline("A", "S")).isEqualTo(5);
        assertThat(port.sellableOnline("A", "S2")).isZero();
        enabled(0);
        assertThat(port.sellableOnline("A", "S")).isZero();
        doThrow(InventoryException.of(InventoryError.STOCK_SHORT)).when(service).reserve(anyString(), anyString(), anyString(), any());
        assertThatThrownBy(() -> port.lockOnline("O1", List.of(need("A", 1)))).isInstanceOf(BizException.class);
        enabled(1);
        jdbc.update("UPDATE prd_sku SET cutoff_at=? WHERE sku_no='A'", java.time.LocalDateTime.now().minusMinutes(1));
        assertThat(port.sellableOnline("A", "S")).isZero();
        assertThat(sold("A")).isZero();
    }

    private void presaleOf(String sku, int quota, int inStock) {
        jdbc.update("UPDATE prd_sku SET presale_quota=? WHERE sku_no=?", quota, sku);
        available(sku, inStock);
    }

    /** 服务上这件货的可用件数 */
    private void available(String sku, int qty) {
        var owner = mock(InventoryClient.Session.class);
        when(client.owner(anyString(), any(), anyString())).thenReturn(owner);
        when(owner.stockAt(any(), any())).thenReturn(List.of(new InventoryHostApi.StockAtRow(sku, qty, 0, 0, qty, 1)));
    }

    private int sold(String sku) {
        return jdbc.queryForObject("SELECT sold_count FROM prd_sku WHERE sku_no=?", Integer.class, sku);
    }

    private List<String> reserved() {
        var sent = ArgumentCaptor.forClass(InventoryReservationApi.Reserve.class);
        verify(service, atLeast(0)).reserve(anyString(), anyString(), anyString(), sent.capture());
        return sent.getAllValues().stream().flatMap(r -> r.lines().stream()
                .map(l -> r.ref() + ":" + l.itemRef() + "=" + l.qty())).toList();
    }

    private static String ref(String sub, String sku) {
        return PresaleArrivals.ref(sub, sku);
    }

    private static InventoryStockApi.ReleaseTo releaseTo(String sub, String sku, int qty) {
        return new InventoryStockApi.ReleaseTo(sub, List.of(new InventoryStockApi.Target(null, sku, qty)));
    }

    private static SkuQty needFor(String sub, String sku, int qty) {
        return new SkuQty(sku, qty, "S", sub, 2);
    }

    private void enabled(int on) {
        var row = new PrdStoreStockSync();
        row.setEnabled(on);
        when(switches.selectOne(any())).thenReturn(row);
    }

    private void row(String store, String sku, int sellable) {
        jdbc.update("INSERT INTO prd_store_sku(entity_no,store_no,sku_no,market,sellable_qty,locked_qty)"
                + " VALUES('M',?,?,'CN',?,0)", store, sku, sellable);
    }

    private int left(String sku) {
        return jdbc.queryForObject("SELECT sellable_qty-locked_qty FROM prd_store_sku WHERE sku_no=?", Integer.class, sku);
    }

    private static SkuQty need(String sku, int qty) {
        return new SkuQty(sku, qty, "S", "SUB", 2);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxied(T target, TransactionInterceptor transactions) {
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(transactions);
        return (T) proxy.getProxy();
    }
}
