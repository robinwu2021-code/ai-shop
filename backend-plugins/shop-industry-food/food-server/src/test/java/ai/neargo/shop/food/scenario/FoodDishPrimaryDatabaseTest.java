package ai.neargo.shop.food.scenario;

import java.math.BigDecimal;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.DishCatalogItemVO;
import ai.neargo.shop.food.dto.DishDetailResultVO;
import ai.neargo.shop.food.dto.DishResultVO;
import ai.neargo.shop.food.dto.ListDishesQuery;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.SaveDishReq;
import ai.neargo.shop.food.server.FoodApplication;
import ai.neargo.shop.food.service.DishService;
import ai.neargo.shop.food.spi.DishInternalApi;
import ai.neargo.shop.spi.product.GoodsCatalogInternalApi;
import ai.neargo.shop.spi.product.SpecValueCatalogInternalApi;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Exercises the actual V1 JSON columns, standalone assembly and both original typed HTTP boundaries. */
@EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE", matches="true")
class FoodDishPrimaryDatabaseTest {
    @Test void typedSaveUsesActualPrimaryDishAuditAndOutboxWithoutTouchingCoreTables() throws Exception {
        var database = new FoodServerDatabase("food_dish_it_");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        var calls = new AtomicInteger();
        server.createContext(GoodsCatalogInternalApi.LOOKUP_PATH, ex -> {
            calls.incrementAndGet();
            assertThat(ex.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("wire");
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(body).contains("\"entityNo\":\"E\"", "\"storeNo\":\"A\"");
            if (body.contains("FOREIGN")) {
                ex.sendResponseHeaders(404, -1);
            } else {
                byte[] response = """
                        {"goodsNo":"G","entityNo":"E","storeNo":"A","title":"原商品",
                         "cover":"base-cover","baseOnSale":false,"auditStatus":"PENDING","version":1,
                         "skus":[{"skuNo":"SKU","spec":"中杯","version":1}]}
                        """.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, response.length);
                ex.getResponseBody().write(response);
            }
            ex.close();
        });
        server.createContext(GoodsCatalogInternalApi.BATCH_PATH, ex -> {
            calls.incrementAndGet();
            assertThat(ex.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("wire");
            assertThat(new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)).contains("G");
            byte[] response="""
                    [{"goodsNo":"G","entityNo":"E","storeNo":"A","title":"原商品","cover":"base-cover",
                      "baseOnSale":false,"auditStatus":"PENDING","version":1}]
                    """.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,response.length);ex.getResponseBody().write(response);ex.close();
        });
        var specCalls = new AtomicInteger();
        server.createContext(SpecValueCatalogInternalApi.BATCH_PATH, ex -> {
            specCalls.incrementAndGet();
            assertThat(ex.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("wire");
            assertThat(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .contains("\"entityNo\":\"E\"", "\"valueNos\":[\"V\"]");
            byte[] response = """
                    [{"valueNo":"V","dimNo":"D","label":"半糖","dimName":"糖度",
                      "valueType":"ENUM","usageType":"PROP","valueScope":"MERCHANT","valueEntityNo":"E",
                      "dimScope":"PLATFORM","dimEntityNo":"PLATFORM","valueVersion":2,"dimVersion":1}]
                    """.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, response.length); ex.getResponseBody().write(response); ex.close();
        });
        server.start();
        try {
            new WebApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                    .withUserConfiguration(FoodApplication.class, ProductPortStubs.class)
                    .withPropertyValues(database.properties())
                    .withPropertyValues("shop.outbox.sources.platform.mode=unified",
                            "shop.outbox.sources.inventory.mode=legacy", "shop.outbox.enabled=false",
                            "shop.services.internal-token=wire", ai.neargo.shop.food.scope.FoodScopeTestSigning.KEY_PROPERTY,
                            "shop.services.targets.PLATFORM=http://127.0.0.1:" + server.getAddress().getPort(),
                            "spring.autoconfigure.exclude=org.springframework.boot.data.redis.autoconfigure."
                                    + "DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure."
                                    + "DataRedisRepositoriesAutoConfiguration")
                    .run(c -> {
                        FoodServerProducerAssertions.verify(c);
                        assertThat(c).hasNotFailed().hasSingleBean(DishService.class)
                                .hasSingleBean(SpecValueCatalogQueryPort.class);
                        assertThat(c.getBean(SpecValueCatalogQueryPort.class).getValues("E", List.of("V")))
                                .extracting(value -> value.label()).containsExactly("半糖");
                        var mvc = MockMvcBuilders.webAppContextSetup(c)
                                .addFilters(c.getBean(FilterChainProxy.class)).build();
                        mvc.perform(post(DishInternalApi.SAVE_PATH).contentType(MediaType.APPLICATION_JSON)
                                .content("{}")).andExpect(status().isUnauthorized());
                        mvc.perform(post(DishInternalApi.SAVE_PATH).header(InternalHttp.TOKEN_HEADER, "wire").with(ai.neargo.shop.food.scope.FoodScopeTestSigning.system())
                                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                                .andExpect(status().isBadRequest());
                        server.createContext("/internal/food/dishes/", ex -> {
                            try {
                                var result = mvc.perform(post(ex.getRequestURI().getPath())
                                        .header(InternalHttp.TOKEN_HEADER,
                                                ex.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).with(ai.neargo.shop.food.scope.FoodScopeTestSigning.system())
                                        .contentType(MediaType.APPLICATION_JSON).content(ex.getRequestBody().readAllBytes()))
                                        .andReturn().getResponse();
                                byte[] bytes = result.getContentAsByteArray();
                                ex.getResponseHeaders().add("Content-Type", "application/json");
                                ex.sendResponseHeaders(result.getStatus(), bytes.length);
                                ex.getResponseBody().write(bytes);
                            } catch (Exception failure) { throw new IllegalStateException(failure); }
                            finally { ex.close(); }
                        });
                        var http = new InternalHttp(name -> Optional.of("http://127.0.0.1:"
                                + server.getAddress().getPort()), "wire");
                        var api = http.client(ServiceName.FOOD, DishInternalApi.class, Duration.ofSeconds(5));
                        DishService remote = new DishService() {
                            @Override public DishResultVO saveDish(String entity,String store,String goods,String actor,
                                    SaveDishReq request,String key) {
                                return api.saveDish(new DishInternalApi.SaveCommand(entity,store,goods,actor,key,request));
                            }
                            @Override public PageData<DishCatalogItemVO> listDishes(String entity,String store,ListDishesQuery query) {
                                return api.listDishes(new DishInternalApi.Lookup(entity,store,query));
                            }
                            @Override public DishDetailResultVO getDish(String entity,String store,String goods) {
                                return api.getDish(new DishInternalApi.Identity(entity,store,goods));
                            }
                        };
                        var sql = new JdbcTemplate(c.getBean(DataSource.class));
                        c.getBean(ProductPortStubs.Goods.class).add("E", "G");
                        var presentation = new DishPresentation("奶茶", List.of(), List.of(), List.of(), List.of("含奶"));
                        var req = new SaveDishReq("SINGLE", 60, presentation,
                                new MeasurementPolicy("EA", "COUNT", 0, null), null);
                        var first = remote.saveDish("E", "A", "G", "operator", req, "original");
                        assertThat(first.dish().presentation().displayName()).isEqualTo("奶茶");
                        assertThat(remote.saveDish("E", "A", "G", "operator", req, "original")).isEqualTo(first);
                        var update = new SaveDishReq("SINGLE", 0, new DishPresentation(null, null, null, null, null),
                                req.measurement(), 0L);
                        var edited = remote.saveDish("E", "A", "G", "operator", update, "edit");
                        assertThat(edited.dish().presentation().displayName()).isNull();
                        assertThat(edited.dish().version()).isEqualTo(1);
                        assertThatThrownBy(() -> remote.saveDish("E", "A", "G", "operator", update, "stale"))
                                .isInstanceOfSatisfying(ServiceCallException.class,
                                        e -> assertThat(e.statusCode()).isEqualTo(409));
                        assertThatThrownBy(() -> remote.saveDish("E", "A", "FOREIGN", "operator", req, "foreign"))
                                .isInstanceOfSatisfying(ServiceCallException.class,
                                        e -> assertThat(e.statusCode()).isEqualTo(404));
                        var options = c.getBean(ProductPortStubs.Options.class);
                        options.seed(new OptionSpecPort.Group("E", "OG", "糖度", BigDecimal.ONE, BigDecimal.ONE, "DRAFT",
                                "{\"mutexSets\":[],\"requires\":[]}", null, 0), new OptionSpecPort.Item("OG", "OI",
                                "SPEC_VALUE", "SUGAR", BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE, 0));
                        options.link("E", new OptionSpecPort.Link("G", "OG", 0));
                        var page=remote.listDishes("E","A",new ListDishesQuery(1,20,"原商品",null));
                        assertThat(page.total()).isEqualTo(1);
                        assertThat(page.records().getFirst().product().cover()).isEqualTo("base-cover");
                        var detail=remote.getDish("E","A","G");
                        assertThat(detail.optionGroups().getFirst().data().items().getFirst().optionItemNo()).isEqualTo("OI");
                        assertThat(detail.coreCatalog().skus()).hasSize(1);
                        assertThat(c.getBean(ProductPortStubs.Goods.class).profile("E", "FNB", "G", false).version())
                                .isEqualTo(1);
                        for (String table : List.of("fnb_operation_receipt", "sys_idempotent")) {
                            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isEqualTo(2);
                        }
                        // 没有人收菜品变更事件，发件箱不留行
                        for (String table : List.of("sys_outbox", "ord_pay_group")) {
                            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
                        }
                    });
            assertThat(calls.get()).isEqualTo(7);
            assertThat(specCalls).hasValue(1);
        } finally {
            server.stop(0);
            executor.shutdownNow();
            database.close();
        }
    }

}
