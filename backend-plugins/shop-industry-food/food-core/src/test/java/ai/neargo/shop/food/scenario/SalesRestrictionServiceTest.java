package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import ai.neargo.shop.event.outbox.PublishReceipt;
import ai.neargo.shop.food.spi.FoodSalesRestrictionChanged;
import ai.neargo.shop.food.dto.SalesRestrictionReq;
import ai.neargo.shop.food.dto.SalesRestrictionQuery;
import ai.neargo.shop.food.mapper.FoodMappers.ActionLogMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.service.SalesRestrictionService;
import ai.neargo.shop.food.service.impl.SalesRestrictionServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Local restrictions are authoritative only for their own scope, never physical inventory. */
class SalesRestrictionServiceTest extends FoodWriteGuardFixture {
    record Context(Fixture fixture, SalesRestrictionService service, AtomicBoolean fail,
            List<FoodSalesRestrictionChanged> events) { }
    private void run(Consumer<Context> task) {
        runner()
                // 按「无订阅者」语义验证（866e3870f）：这里登记自己的仅归档路由，不用共享夹具的测试订阅者
                .withPropertyValues("test.policy.subscriber=false")
                .withUserConfiguration(StorePolicyPublicationTest.Publication.class).run(c -> {
            var f = prepare(c); StorePolicyPublicationTest.createPolicyTables(f);
            ProductTables.create(f.sql());
            f.sql().execute("CREATE TABLE fnb_action_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),action_no VARCHAR(32),"
                    + "store_no VARCHAR(32),object_type VARCHAR(32),object_no VARCHAR(64),action VARCHAR(32),"
                    + "operator_no VARCHAR(64),request_no VARCHAR(128),reason VARCHAR(255),before_ref VARCHAR(128),"
                    + "after_ref VARCHAR(128),created_by VARCHAR(64),created_at DATETIME(3),updated_by VARCHAR(64),"
                    + "updated_at DATETIME(3),version BIGINT DEFAULT 0,deleted INT DEFAULT 0)");
            f.sql().update("INSERT INTO ind_store_policy(tenant_no,industry_code,entity_no,policy_no,store_no,timezone) VALUES('MAIN','FNB','E','P1','A','UTC')");
            var template = c.getBean(SqlSessionTemplate.class);
            // 共享夹具不再带操作日志表与它的 Mapper，这里自己建
            if (!template.getConfiguration().hasMapper(ActionLogMapper.class))
                template.getConfiguration().addMapper(ActionLogMapper.class);
            var fail = new AtomicBoolean();
            var events = new ArrayList<FoodSalesRestrictionChanged>();
            GoodsCatalogQueryPort goods = new GoodsCatalogQueryPort() {
                @Override public SkuIdentityFact getSku(String e, String s, String sku) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    return new SkuIdentityFact(sku, "G", e, s, 0);
                }
                @Override public GoodsFact getGoods(String e, String s, String g) { throw new
                        UnsupportedOperationException(); }
                @Override public List<GoodsSummary> getGoodsBatch(String e, String s, List<String> g) {
                    throw new UnsupportedOperationException();
                }
            };
            var service = new SalesRestrictionServiceImpl(ProductTables.quotas(template),
                    template.getMapper(StorePolicyMapper.class),
                    FoodAuditFault.failAfterInsert(template.getMapper(ActionLogMapper.class), fail::get,
                            "after-restriction-audit"),
                    c.getBean(RequestIdempotencyPort.class), c.getBean(ObjectMapper.class), c.getBean(PlatformTransactionManager.class),
                    Clock.fixed(Instant.parse("2026-10-21T12:00:00Z"), ZoneOffset.UTC), goods,
                    (event, options) -> {
                        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                        events.add((FoodSalesRestrictionChanged) event);
                        return new PublishReceipt("EV", true);
                    });
            task.accept(new Context(f, service, fail, events));
        });
    }
    private SalesRestrictionReq req(String mode, String no, Long version, Instant expiry) {
        return new SalesRestrictionReq("S1", mode, no, version,
                mode.equals("QUOTA") ? new BigDecimal("2") : null, null, null, expiry, "test", "POS", "DINE_IN");
    }
    @Test void rejectsUnsupportedScopesWithoutPersistenceAndKeepsNullWildcards() {
        run(c -> {
            for (var scope:List.of(List.of("WEB","PICKUP"),List.of("H5","PICK_UP"),
                    List.of("h5","PICKUP"),List.of("CHANNEL","DINE_IN"))) {
                var invalid=new SalesRestrictionReq("S1","SOLD_OUT",null,null,null,null,null,null,"scope",
                        scope.get(0),scope.get(1));
                assertThatThrownBy(() -> c.service.manage("E","A","U",invalid,"invalid-scope"))
                        .isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> c.service.evaluate("E","A","S1",scope.get(0),scope.get(1)))
                        .isInstanceOf(RuntimeException.class);
            }
            for (String table:List.of("prd_sales_quota","fnb_action_log","sys_idempotent")) {
                assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM "+table,Integer.class)).isZero();
            }
            var wildcard=new SalesRestrictionReq("S1","SOLD_OUT",null,null,null,null,null,null,"all",null,null);
            c.service.manage("E","A","U",wildcard,"wildcard");
            assertThat(c.service.evaluate("E","A","S1","H5","PICKUP").blocked()).isTrue();
        });
    }
    @Test void createsScopedRestrictionReplaysAndRequiresActorAndCasForClear() {
        run(c -> {
            var req = req("SOLD_OUT", null, null, null);
            var row = c.service.manage("E", "A", "U", req, "k1");
            assertThat(c.service.manage("E", "A", "U", req, "k1")).isEqualTo(row);
            assertThatThrownBy(() -> c.service.manage("E", "A", "V", req, "k1")).isInstanceOf(RuntimeException.class);
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").blocked()).isTrue();
            assertThat(c.service.evaluate("E", "A", "S1", "H5", "DINE_IN").blocked()).isFalse();
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").originalStockKnown()).isFalse();
            assertThatThrownBy(() -> c.service.manage("E", "A", "U", req("CLEAR", row.restrictionNo(), 9L, null),
                    "stale")).isInstanceOf(RuntimeException.class);
            var clear = new SalesRestrictionReq("S1", "CLEAR", row.restrictionNo(), 0L, null, null,
                    null, null, "test", null, null);
            var cleared = c.service.manage("E", "A", "U", clear, "clear");
            assertThat(cleared.status()).isEqualTo("CLEARED");
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").blocked()).isFalse();
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_action_log",
                    Integer.class)).isEqualTo(2);
            // 其他设备靠这两条重新拉菜单；重放、被拒的不发
            assertThat(c.events).extracting(FoodSalesRestrictionChanged::skuNo, FoodSalesRestrictionChanged::mode,
                            FoodSalesRestrictionChanged::action, FoodSalesRestrictionChanged::storeNo)
                    .containsExactly(tuple("S1", "SOLD_OUT", "CREATE", "A"), tuple("S1", "SOLD_OUT", "CLEAR", "A"));
        });
    }
    @Test void expiryRestoresRestrictionWithoutInventoryWritesAndReportsRemainingQuota() {
        run(c -> {
            c.service.manage("E", "A", "U", new SalesRestrictionReq("S1", "SOLD_OUT", null, null, null, null,
                    Instant.parse("2026-10-21T10:00:00Z"), Instant.parse("2026-10-21T12:00:00Z"),
                    "expired", null, null), "expired");
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").blocked()).isFalse();
            assertThat(c.service.list("E", "A", new SalesRestrictionQuery(1, 20, "S1", "EXPIRED"))
                    .records()).hasSize(1);
            c.service.manage("E", "A", "U", req("QUOTA", null, null, null), "quota");
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").remainingQuota())
                    .isEqualByComparingTo("2");
        });
    }
    @Test void dailyQuotaUsesOriginalStoreCutoffAndRestoresAtItsEnd() {
        run(c -> {
            c.fixture.sql().update("UPDATE ind_store_policy SET timezone='Asia/Shanghai',cutover_minute=240");
            var r = c.service.manage("E", "A", "U", new SalesRestrictionReq("S1", "QUOTA", null, null,
                    new BigDecimal("3"), LocalDate.parse("2026-10-20"), null, null,
                    "daily", null, null), "daily");
            assertThat(r.startsAt()).isEqualTo(Instant.parse("2026-10-19T20:00:00Z"));
            assertThat(r.expiresAt()).isEqualTo(Instant.parse("2026-10-20T20:00:00Z"));
            assertThat(r.status()).isEqualTo("EXPIRED");
            assertThat(c.service.evaluate("E", "A", "S1", "POS", "DINE_IN").remainingQuota()).isNull();
        });
    }
    @Test void auditFailureRollsBackRestrictionAuditAndIdempotency() {
        run(c -> {
            c.fail.set(true);
            assertThatThrownBy(() -> c.service.manage("E", "A", "U", req("SOLD_OUT", null, null, null), "fail"))
                    .isInstanceOf(IllegalStateException.class);
            for (String table : List.of("prd_sales_quota", "fnb_action_log", "sys_idempotent")) {
                assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
            }
        });
    }
}
