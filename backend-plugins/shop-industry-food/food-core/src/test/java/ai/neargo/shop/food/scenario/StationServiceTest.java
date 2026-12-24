package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.StationContracts.CreateStationReq;
import ai.neargo.shop.food.dto.StationContracts.ListSkuRoutesReq;
import ai.neargo.shop.food.dto.StationContracts.UpdateStationReq;
import ai.neargo.shop.food.dto.StationContracts.ReplaceStationRoutesReq;
import ai.neargo.shop.food.dto.StationContracts.SkuRouteStationVO;
import ai.neargo.shop.food.dto.StationContracts.SkuRouteVO;
import ai.neargo.shop.food.dto.StationContracts.StationRouteInput;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.policy.StationPublicationSource;
import ai.neargo.shop.food.service.impl.StationServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.GoodsSummary;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Primary-schema tests cover station ownership and immutable route counters rather than mapper stubs. */
class StationServiceTest extends FoodWriteGuardFixture {
    private void run(BiConsumer<AssertableApplicationContext, Fixture> test) {
        runner()
                // 按「无订阅者」语义验证（866e3870f）：这里登记自己的仅归档路由，不用共享夹具的测试订阅者
                .withPropertyValues("test.policy.subscriber=false")
                .withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class, Stations.class).run(c -> {
                    var f = new OptionGroupServiceTest().fixture(c);
                    for (String store : List.of("A","B")) f.sql().update(
                            "INSERT INTO ind_store_policy(tenant_no,industry_code,entity_no,store_no,policy_no) VALUES('MAIN','FNB',?,?,?)",
                            "E",store,"POL-"+store);
                    String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                            + "entity_no VARCHAR(32),created_at DATETIME(3),created_by VARCHAR(32),"
                            + "updated_at DATETIME(3),updated_by VARCHAR(32),version BIGINT DEFAULT 0,"
                            + "deleted INT DEFAULT 0,";
                    f.sql().execute("CREATE TABLE fnb_station (" + common + "station_no VARCHAR(32) UNIQUE,"
                            + "store_no VARCHAR(32),name VARCHAR(64),station_type VARCHAR(24),enabled BOOLEAN,"
                            + "published_revision_no VARCHAR(32))");
                    test.accept(c, f);
                });
    }
    @Test void createUpdateReadListScopeCasAndActorBoundReplay() {
        run((c,f) -> {
            var s = c.getBean(StationService.class);
            var a = s.createStation("E","A","actor",new CreateStationReq(" 热厨 ","HOT"),"create");
            assertThat(a.version()).isZero();
            assertThat(s.createStation("E","A","actor",new CreateStationReq(" 热厨 ","HOT"),"create"))
                    .isEqualTo(a);
            assertThat(s.getStation("E","A",a.configNo()).config().name()).isEqualTo("热厨");
            code(() -> s.getStation("E","B",a.configNo()), ErrorCode.NOT_FOUND);
            code(() -> s.createStation("E","A","other",new CreateStationReq("热厨","HOT"),"create"),
                    ErrorCode.NOT_FOUND);
            var changed = s.updateStation("E","A",a.configNo(),"actor",
                    new UpdateStationReq(0L,"冷厨","COLD",false),"update");
            assertThat(changed.version()).isEqualTo(1);
            code(() -> s.updateStation("E","A",a.configNo(),"actor",
                    new UpdateStationReq(0L,"x","HOT",true),"stale"), ErrorCode.CONFLICT);
            s.createStation("E","B","actor",new CreateStationReq("外店","BAR"),"other-store");
            assertThat(s.listStations("E","A",1,20).total()).isEqualTo(1);
            assertThat(s.listStations("E","A",1,20).records().getFirst().enabled()).isFalse();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt",Integer.class)).isEqualTo(3);
        });
    }
    @Test void routesRejectDisabledForeignAndDuplicateRoleAndPreserveVersionAfterClear() {
        run((c,f) -> {
            var s=c.getBean(StationService.class);
            String a=s.createStation("E","A","actor",new CreateStationReq("热厨","HOT"),"a").configNo();
            String b=s.createStation("E","B","actor",new CreateStationReq("酒吧","BAR"),"b").configNo();
            code(() -> s.replaceRoutes("E","A","SKU","actor",routes(0,b),"foreign"),ErrorCode.BAD_REQUEST);
            var result=s.replaceRoutes("E","A","SKU","actor",routes(0,a),"route");
            assertThat(result.version()).isEqualTo(1);
            assertThat(s.replaceRoutes("E","A","SKU","actor",routes(0,a),"route")).isEqualTo(result);
            code(() -> s.replaceRoutes("E","A","SKU","actor",routes(0,a),"stale"),ErrorCode.CONFLICT);
            code(() -> s.replaceRoutes("E","A","SKU","actor",new ReplaceStationRoutesReq(1L,List.of(
                    new StationRouteInput(a,"MAKE"),new StationRouteInput(a,"MAKE"))),"duplicate"),
                    ErrorCode.BAD_REQUEST);
            s.replaceRoutes("E","A","SKU","actor",new ReplaceStationRoutesReq(1L,List.of()),"clear");
            assertThat(s.getRoutes("E","A","SKU").version()).isEqualTo(2);
            assertThat(s.getRoutes("E","A","SKU").routes()).isEmpty();
            s.replaceRoutes("E","A","SKU","actor",routes(2,a),"readd");
            assertThat(s.getRoutes("E","A","SKU").version()).isEqualTo(3);
            s.updateStation("E","A",a,"actor",new UpdateStationReq(0L,"热厨","HOT",false),"disable");
            code(() -> s.replaceRoutes("E","A","SKU","actor",routes(3,a),"disabled"),ErrorCode.BAD_REQUEST);
        });
    }
    @Test void authorityReadsOutsideTransactionAndAuditFailureRollsBackRoutesAndReceipt() {
        run((c,f) -> {
            var s=c.getBean(StationService.class); var state=c.getBean(State.class);
            String a=s.createStation("E","A","actor",new CreateStationReq("热厨","HOT"),"a").configNo();
            s.replaceRoutes("E","A","SKU","actor",routes(0,a),"route");
            state.fail.set(true);
            assertThatThrownBy(() -> s.replaceRoutes("E","A","SKU","actor",
                    new ReplaceStationRoutesReq(1L,List.of()),"fail")).isInstanceOf(IllegalStateException.class);
            assertThat(s.getRoutes("E","A","SKU").version()).isEqualTo(1);
            assertThat(s.getRoutes("E","A","SKU").routes()).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent",Integer.class)).isEqualTo(2);
            state.outage.set(true);
            assertThat(s.replaceRoutes("E","A","SKU","actor",routes(0,a),"route").version()).isEqualTo(1);
            assertThatThrownBy(() -> s.replaceRoutes("E","A","SKU","actor",routes(1,a),"new"))
                    .isInstanceOf(IllegalStateException.class);
        });
    }
    @Test void initialEmptyRouteIsNoOpAndMultistationRolesFreezeCapturedVersion() {
        run((c,f) -> {
            var s=c.getBean(StationService.class);
            assertThat(s.replaceRoutes("E","A","SKU","actor",
                    new ReplaceStationRoutesReq(0L,List.of()),"empty").version()).isZero();
            String a=s.createStation("E","A","actor",new CreateStationReq("热厨","HOT"),"a").configNo();
            String b=s.createStation("E","A","actor",new CreateStationReq("打包","PACK"),"b").configNo();
            s.replaceRoutes("E","A","SKU","actor",new ReplaceStationRoutesReq(0L,List.of(
                    new StationRouteInput(a,"MAKE"),new StationRouteInput(b,"PACK"),
                    new StationRouteInput(a,"ASSEMBLE"))),"multi");
            assertThat(s.getRoutes("E","A","SKU").routes()).extracting(StationRouteInput::taskRole)
                    .containsExactly("ASSEMBLE","MAKE","PACK");
            var source=new StationPublicationSource(
                    c.getBean(StationMapper.class),c.getBean(StationRoutePort.class),() -> true);
            var captured=f.tx().execute(tx -> source.capture("E","A",a,true));
            assertThat(captured.routes()).hasSize(2);
            assertThat(captured.routes()).allMatch(r -> r.routeVersion()==1);
            s.replaceRoutes("E","A","SKU","actor",new ReplaceStationRoutesReq(1L,List.of()),"clear");
            assertThat(captured.routes()).hasSize(2);
            assertThat(source.capture("E","A",a,false).routes()).isEmpty();
        });
    }
    @Test void listsSkuRoutesOfTheStoreInBatchesAndCanKeepOnlyUnassignedOnes() {
        run((c, f) -> {
            var routes = mock(StationRoutePort.class, delegatesTo(c.getBean(StationRoutePort.class)));
            var catalog = mock(GoodsCatalogQueryPort.class);
            when(catalog.getSku(anyString(), anyString(), anyString())).thenAnswer(i ->
                    new GoodsCatalogQueryPort.SkuIdentityFact(i.getArgument(2), "G1", i.getArgument(0),
                            i.getArgument(1), 0));
            // OUTSIDE 是同一主体别家门店的菜，商品接口不返回
            when(catalog.getGoodsBatch(eq("E"), eq("A"), anyList())).thenReturn(List.of(
                    new GoodsSummary("G1", "E", "A", "牛肉面", null, true, "APPROVED", 0),
                    new GoodsSummary("G2", "E", "A", "米饭", null, true, "APPROVED", 0)));
            var goods = mock(IndustryGoodsPort.class);
            when(goods.profiles("E", DishProfiles.INDUSTRY)).thenReturn(List.of(profile("G1"), profile("G2"),
                    profile("OUTSIDE")));
            var skus = mock(InventoryProductPort.class);
            when(skus.skusOfGoods(anyCollection())).thenReturn(List.of(sku(4, "S4", "G2"), sku(2, "S2", "G1"),
                    sku(1, "S1", "G1"), sku(3, "S3", "G1"), sku(9, "S1", "G1")));
            ObjectProvider<InventoryProductPort> provider = mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(skus);
            var manager = c.getBean(PlatformTransactionManager.class);
            var s = new StationServiceImpl(c.getBean(StationMapper.class), routes, c.getBean(ConfigReceipts.class),
                    c.getBean(RequestIdempotencyPort.class), c.getBean(ObjectMapper.class), manager, manager, catalog);
            s.setSkuSources(new DishProfiles(goods, c.getBean(ObjectMapper.class)), provider);
            String hot = s.createStation("E", "A", "actor", new CreateStationReq("热厨", "HOT"), "a").configNo();
            String bar = s.createStation("E", "A", "actor", new CreateStationReq("吧台", "BAR"), "b").configNo();
            String other = s.createStation("E", "B", "actor", new CreateStationReq("外店", "HOT"), "c").configNo();
            s.replaceRoutes("E", "A", "S1", "actor", routes(0, hot), "s1");
            s.replaceRoutes("E", "A", "S2", "actor", routes(0, bar), "s2");
            s.replaceRoutes("E", "A", "S2", "actor", new ReplaceStationRoutesReq(1L, List.of()), "s2-clear");
            s.replaceRoutes("E", "B", "S3", "actor", routes(0, other), "s3-other-store");
            s.updateStation("E", "A", hot, "actor", new UpdateStationReq(0L, "热厨", "HOT", false), "off");
            clearInvocations(routes);

            var all = s.listSkuRoutes("E", "A", new ListSkuRoutesReq(1, 3, null));
            assertThat(all.total()).isEqualTo(4);
            assertThat(all.records()).extracting(SkuRouteVO::skuNo).containsExactly("S1", "S2", "S3");
            assertThat(all.records().getFirst()).isEqualTo(new SkuRouteVO("S1", "G1", "牛肉面", "规格1", "SINGLE", 1,
                    List.of(new SkuRouteStationVO(hot, "热厨", "MAKE", false))));
            assertThat(all.records().get(1).version()).as("撤空后仍是真实版本，才能接着提交").isEqualTo(2);
            assertThat(all.records().get(2).routes()).as("别家门店的分单不算").isEmpty();
            verify(routes, times(1)).routesOfGoods(eq("E"), eq("A"), anyCollection());
            verify(routes, never()).routesOfSku(anyString(), anyString(), anyString(), anyBoolean());

            assertThat(s.listSkuRoutes("E", "A", new ListSkuRoutesReq(2, 3, false)).records())
                    .extracting(SkuRouteVO::skuNo).containsExactly("S4");
            var unassigned = s.listSkuRoutes("E", "A", new ListSkuRoutesReq(2, 2, true));
            assertThat(unassigned.total()).isEqualTo(3);
            assertThat(unassigned.records()).extracting(SkuRouteVO::skuNo).containsExactly("S4");
            assertThat(s.listSkuRoutes("E", "A", new ListSkuRoutesReq(9, 20, null)).records()).isEmpty();
            code(() -> s.listSkuRoutes("E", "A", new ListSkuRoutesReq(1, 101, null)), ErrorCode.BAD_REQUEST);
        });
    }
    private static IndustryGoodsPort.Profile profile(String goodsNo) {
        return new IndustryGoodsPort.Profile("E", goodsNo, "{\"dishKind\":\"SINGLE\",\"status\":\"ACTIVE\"}", 0);
    }
    private static InventoryProductPort.SkuFact sku(long id, String skuNo, String goodsNo) {
        return new InventoryProductPort.SkuFact(id, skuNo, goodsNo, "E", "规格" + id, "份", 0);
    }
    static ReplaceStationRoutesReq routes(long version,String station) {
        return new ReplaceStationRoutesReq(version,List.of(new StationRouteInput(station,"MAKE")));
    }
    static void code(Runnable call,ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
    static class State { final AtomicBoolean fail=new AtomicBoolean(); final AtomicBoolean outage=new AtomicBoolean(); }
    @Configuration(proxyBeanMethods=false)
    static class Stations {
        @Bean State stationState() { return new State(); }
        @Bean MapperFactoryBean<StationMapper> stationHeads(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var b=new MapperFactoryBean<>(StationMapper.class); b.setSqlSessionTemplate(t); return b;
        }
        @Bean StationService stationService(StationMapper heads,StationRoutePort routes,OperationReceiptMapper actions,
                RequestIdempotencyPort idem,ObjectMapper json,PlatformTransactionManager manager,State state) {
            var catalog=mock(GoodsCatalogQueryPort.class);
            when(catalog.getSku(anyString(),anyString(),anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                if(state.outage.get()) throw new IllegalStateException("authority unavailable");
                return new GoodsCatalogQueryPort.SkuIdentityFact(i.getArgument(2),"G",
                        i.getArgument(0),i.getArgument(1),0);
            });
            var checked = new ConfigReceipts(FoodAuditFault.failAfterInsert(actions,state.fail::get,"after-station-audit"), manager);
            return new StationServiceImpl(heads,routes,checked,idem,json,manager,manager,catalog);
        }
    }
}
