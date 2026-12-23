package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.SalesQuotaClaimSource;
import ai.neargo.shop.food.dto.SalesQuotaClaimVO;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.service.impl.SalesQuotaClaimServiceImpl;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.UUID;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.ConcurrencyFailureException;

/** Real decimal counters and original claims use the existing primary transaction and native row locks. */
class SalesQuotaClaimServiceTest extends FoodWriteGuardFixture {
    private record Context(Fixture fixture, SalesQuotaClaimService service, SalesQuotaPort port,
            StorePolicyMapper policies) { }
    private void run(Consumer<Context> task) {
        runner().run(context -> {
            Fixture f = prepare(context);
            StorePolicyPublicationTest.createPolicyTables(f);
            ProductTables.create(f.sql());
            ProductTables.fractionalClaims(f.sql());
            f.sql().update("INSERT INTO ind_store_policy(tenant_no,industry_code,entity_no,policy_no,store_no,timezone,cutover_minute) VALUES('MAIN','FNB','E','P','A','UTC',240)");
            SqlSessionTemplate template = context.getBean(SqlSessionTemplate.class);
            for (Class<?> type : List.of(StorePolicyMapper.class, OrderBatchMapper.class)) {
                if (!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
            }
            SalesQuotaClaimService service = new SalesQuotaClaimServiceImpl(ProductTables.quotas(template),
                    template.getMapper(StorePolicyMapper.class), template.getMapper(OrderBatchMapper.class),
                    Clock.fixed(Instant.parse("2026-10-21T12:00:00Z"), ZoneOffset.UTC));
            task.accept(new Context(f, service, ProductTables.quotas(template),
                    template.getMapper(StorePolicyMapper.class)));
        });
    }
    private void quota(Context c, String no, String quantity) {
        ProductTables.quota(c.fixture.sql(), "E", "A", "SKU", no, new BigDecimal(quantity));
    }
    private SalesQuotaClaimSource source(String ref, String quantity) {
        return new SalesQuotaClaimSource(ref, "SKU", new BigDecimal(quantity));
    }
    private List<SalesQuotaClaimVO> reserve(Context c, String batch, String quantity) {
        return c.fixture.tx().execute(tx -> c.service.reserve("E", "A", batch, "POS", "DINE_IN",
                List.of(source("LINE", quantity))));
    }
    private BigDecimal counter(Context c, String no, String column) {
        return c.fixture.sql().queryForObject("SELECT " + column + " FROM prd_sales_quota WHERE restriction_no=?",
                BigDecimal.class, no);
    }

    @Test void decimalSourceDedupClaimsEveryOverlapAndConsumeCannotBeReleasedAsRefund() {
        run(c -> {
            quota(c, "R1", "5"); quota(c, "R2", "6");
            List<SalesQuotaClaimSource> facts = List.of(source("LINE1", "2.500"), source("LINE1", "2.5"),
                    source("LINE2", "1.25"));
            var first = c.fixture.tx().execute(tx -> c.service.reserve("E", "A", "B", "POS", "DINE_IN", facts));
            var replay = c.fixture.tx().execute(tx -> c.service.reserve("E", "A", "B", "POS", "DINE_IN", facts));
            assertThat(first).hasSize(2);
            assertThat(replay).extracting(SalesQuotaClaimVO::claimNo)
                    .containsExactlyElementsOf(first.stream().map(SalesQuotaClaimVO::claimNo).toList());
            assertThat(counter(c, "R1", "reserved_qty")).isEqualByComparingTo("3.75");
            assertThat(counter(c, "R2", "reserved_qty")).isEqualByComparingTo("3.75");
            c.fixture.tx().execute(tx -> c.service.consume("E", "A", "B"));
            c.fixture.tx().execute(tx -> c.service.consume("E", "A", "B"));
            assertThat(counter(c, "R1", "reserved_qty")).isEqualByComparingTo("0");
            assertThat(counter(c, "R1", "consumed_qty")).isEqualByComparingTo("3.75");
            assertThatThrownBy(() -> c.fixture.tx().execute(tx -> c.service.release("E", "A", "B")))
                    .isInstanceOfSatisfying(BizException.class, failure -> assertThat(failure.errorCode())
                            .isEqualTo(ErrorCode.CONFLICT));
            assertThat(counter(c, "R1", "consumed_qty")).isEqualByComparingTo("3.75");
        });
    }

    @Test void staleReservedClaimsFollowWhatHappenedToTheirBatch() {
        run(c -> {
            var db = c.fixture.sql();
            db.execute("CREATE TABLE fnb_order_batch (id BIGINT AUTO_INCREMENT PRIMARY KEY,entity_no VARCHAR(32),"
                    + "store_no VARCHAR(32),batch_no VARCHAR(32),status VARCHAR(24),deleted INT DEFAULT 0)");
            quota(c, "R1", "10");
            for (String batch : List.of("ACCEPTED", "CANCELLED", "LOST", "UNKNOWN", "FRESH")) {
                reserve(c, batch, "1");
                if ("LOST".equals(batch)) continue;
                db.update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status) VALUES('E','A',?,?)",
                        batch, "FRESH".equals(batch) ? "ACCEPTED" : batch);
            }
            db.update("UPDATE prd_stock_lock SET locked_at='2026-10-21 11:00:00'");
            db.update("UPDATE prd_stock_lock SET locked_at='2026-10-21 11:59:00' WHERE batch_no='FRESH'");
            var before = Instant.parse("2026-10-21T11:55:00Z");
            // 受理的转正、取消的释放；批次没落库的也释放；批次还在途的、还没到时限的不动；再跑一轮没有可做的
            int first = c.fixture.tx().execute(tx -> c.service.settleStale(before, 50));
            int second = c.fixture.tx().execute(tx -> c.service.settleStale(before, 50));
            assertThat(first).isEqualTo(3);
            assertThat(second).isZero();
            assertThat(db.queryForList("SELECT status FROM prd_stock_lock ORDER BY batch_no", String.class))
                    .containsExactly("CONFIRMED", "RELEASED", "LOCKED", "RELEASED", "LOCKED");
            assertThat(counter(c, "R1", "reserved_qty")).isEqualByComparingTo("2");
            assertThat(counter(c, "R1", "consumed_qty")).isEqualByComparingTo("1");
        });
    }
    /** 分库：占用在商品库已提交，批次在行业库回滚；批次状态只能从行业库读到，占用由定时收尾放掉。 */
    @Test void claimCommittedInTheProductDatabaseIsReleasedWhenTheIndustryBatchRolledBack() {
        run(c -> {
            var product = c.fixture.sql();
            var industrySource = new DriverManagerDataSource("jdbc:h2:mem:quota_industry_" + UUID.randomUUID()
                    + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            var industry = new JdbcTemplate(industrySource);
            industry.execute("CREATE TABLE fnb_order_batch (id BIGINT AUTO_INCREMENT PRIMARY KEY,entity_no VARCHAR(32),"
                    + "store_no VARCHAR(32),batch_no VARCHAR(32),status VARCHAR(24),deleted INT DEFAULT 0)");
            var configuration = new MybatisConfiguration(new Environment("industry",
                    new SpringManagedTransactionFactory(), industrySource));
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(OrderBatchMapper.class);
            var batches = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration))
                    .getMapper(OrderBatchMapper.class);
            var service = new SalesQuotaClaimServiceImpl(c.port, c.policies, batches,
                    Clock.fixed(Instant.parse("2026-10-21T12:00:00Z"), ZoneOffset.UTC));
            var order = new TransactionTemplate(new DataSourceTransactionManager(industrySource));
            quota(c, "R1", "10");
            for (String batch : List.of("KEPT", "LOST")) {
                var placing = catchThrowable(() -> order.executeWithoutResult(outer -> {
                    industry.update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status)"
                            + " VALUES('E','A',?,'ACCEPTED')", batch);
                    c.fixture.tx().executeWithoutResult(inner -> service.reserve("E", "A", batch, "POS", "DINE_IN",
                            List.of(source("LINE", "1"))));
                    if ("LOST".equals(batch)) throw new IllegalStateException("industry rolled back");
                }));
                assertThat(placing == null).isEqualTo("KEPT".equals(batch));
            }
            assertThat(industry.queryForList("SELECT batch_no FROM fnb_order_batch", String.class))
                    .containsExactly("KEPT");
            assertThat(counter(c, "R1", "reserved_qty")).isEqualByComparingTo("2");

            int settled = c.fixture.tx().execute(tx ->
                    service.settleStale(Instant.parse("2026-10-21T12:00:01Z"), 50));

            assertThat(settled).isEqualTo(2);
            assertThat(product.queryForList("SELECT status FROM prd_stock_lock ORDER BY batch_no", String.class))
                    .containsExactly("CONFIRMED", "RELEASED");
            assertThat(counter(c, "R1", "reserved_qty")).isEqualByComparingTo("0");
            assertThat(counter(c, "R1", "consumed_qty")).isEqualByComparingTo("1");
        });
    }

    @Test void transactionRollbackAndReleasedClaimsNeverReopenAdmission() {
        run(c -> {
            quota(c, "R", "5");
            assertThatThrownBy(() -> c.fixture.tx().execute(tx -> {
                c.service.reserve("E", "A", "ROLLBACK", "POS", "DINE_IN", List.of(source("L", "2")));
                throw new IllegalStateException("batch-stage-failed");
            })).hasMessage("batch-stage-failed");
            assertThat(counter(c, "R", "reserved_qty")).isEqualByComparingTo("0");
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM prd_stock_lock", Integer.class)).isZero();
            reserve(c, "B", "2");
            assertThatThrownBy(() -> reserve(c, "B", "3")).isInstanceOf(BizException.class);
            c.fixture.tx().execute(tx -> c.service.release("E", "A", "B"));
            c.fixture.tx().execute(tx -> c.service.release("E", "A", "B"));
            assertThat(counter(c, "R", "reserved_qty")).isEqualByComparingTo("0");
            assertThatThrownBy(() -> reserve(c, "B", "2")).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> c.fixture.tx().execute(tx -> c.service.consume("E", "A", "B")))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> c.service.release("E", "A", "B")).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test void respectsSourceFulfillmentAndCutoverDateAndRejectsUnsupportedModesOrAmbiguousSources() {
        run(c -> {
            quota(c, "DAILY", "2"); quota(c, "OTHER_DAY", "0.1"); quota(c, "H5_ONLY", "0.1");
            c.fixture.sql().update("UPDATE ind_store_policy SET cutover_minute=840");
            c.fixture.sql().update("UPDATE prd_sales_quota SET business_date='2026-10-20' WHERE restriction_no='DAILY'");
            c.fixture.sql().update("UPDATE prd_sales_quota SET business_date='2026-10-21' WHERE restriction_no='OTHER_DAY'");
            c.fixture.sql().update("UPDATE prd_sales_quota SET order_source='H5' WHERE restriction_no='H5_ONLY'");
            assertThat(reserve(c, "B", "1.5")).extracting(SalesQuotaClaimVO::restrictionNo).containsExactly("DAILY");
            assertThatThrownBy(() -> c.fixture.tx().execute(tx -> c.service.reserve("E", "A", "DUP", "POS", "DINE_IN",
                    List.of(source("SAME", "1"), source("SAME", "2")))))
                    .isInstanceOf(BizException.class);
            quota(c, "STOP", "9");
            c.fixture.sql().update("UPDATE prd_sales_quota SET mode='SOLD_OUT',quota_qty=0 WHERE restriction_no='STOP'");
            assertThatThrownBy(() -> reserve(c, "STOPPED", "0.1")).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            c.fixture.sql().update("UPDATE prd_sales_quota SET mode='PREORDER_LIMIT',quota_qty=9 WHERE restriction_no='STOP'");
            assertThatThrownBy(() -> reserve(c, "UNSUPPORTED", "0.1")).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        });
    }

    @Test void concurrentBatchesNeverOversellTheQuota() {
        run(c -> {
            quota(c, "R", "3");
            int rivals = 8;
            CyclicBarrier start = new CyclicBarrier(rivals);
            try (var workers = Executors.newFixedThreadPool(rivals)) {
                var results = IntStream.range(0, rivals)
                        .mapToObj(n -> workers.submit(() -> compete(c, start, "B" + n))).toList();
                int won = 0;
                for (var result : results) if (result.get(60, TimeUnit.SECONDS)) won++;
                assertThat(won).isBetween(1, 3);
                assertThat(counter(c, "R", "reserved_qty")).isEqualByComparingTo(BigDecimal.valueOf(won));
                assertThat(c.fixture.sql().queryForObject("SELECT SUM(qty) FROM prd_stock_lock", Integer.class))
                        .isEqualTo(won);
            } catch (Exception failure) { throw new IllegalStateException(failure); }
        });
    }
    private boolean compete(Context c, CyclicBarrier start, String batch) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try { reserve(c, batch, "1"); return true; }
        catch (BizException | ConcurrencyFailureException rejected) { return false; }
    }

    @Test void staleRuleVersionCannotMoveTheCounter() {
        run(c -> {
            quota(c, "R", "3");
            var port = c.port;
            var read = port.uncleared("E", "A", List.of("SKU"), false).getFirst();
            var at = LocalDateTime.of(2026, 10, 21, 12, 0);
            c.fixture.tx().executeWithoutResult(tx -> {
                assertThat(port.count(read, new BigDecimal("4"), BigDecimal.ZERO, at, "T")).as("超过总量").isFalse();
                assertThat(port.count(read, new BigDecimal("2"), BigDecimal.ZERO, at, "T")).isTrue();
                assertThat(port.count(read, new BigDecimal("3"), BigDecimal.ZERO, at, "T")).as("旧版本").isFalse();
            });
            assertThat(counter(c, "R", "reserved_qty")).isEqualByComparingTo("2");
        });
    }

    @Test void withoutTheExtraColumnOnlyFractionsAreRejected() {
        run(c -> {
            c.fixture.sql().execute("ALTER TABLE prd_stock_lock DROP COLUMN claim_qty");
            quota(c, "R", "5");
            assertThatThrownBy(() -> reserve(c, "WEIGHED", "0.5")).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
            assertThat(counter(c, "R", "reserved_qty")).isEqualByComparingTo("0");
            assertThat(reserve(c, "WHOLE", "2")).extracting(SalesQuotaClaimVO::quantity)
                    .allSatisfy(quantity -> assertThat(quantity).isEqualByComparingTo("2"));
            c.fixture.tx().execute(tx -> c.service.consume("E", "A", "WHOLE"));
            assertThat(counter(c, "R", "consumed_qty")).isEqualByComparingTo("2");
        });
    }

    @Test void claimsAreInvisibleToSellableStockLocks() {
        run(c -> {
            quota(c, "R", "5");
            var claim = reserve(c, "B", "1").getFirst();
            var row = c.fixture.sql().queryForMap("SELECT lock_type,lock_no,sku_no,fulfillment_ref FROM prd_stock_lock");
            assertThat(row.get("lock_type")).isEqualTo("QUOTA");
            assertThat(row.get("lock_no")).isEqualTo(claim.claimNo());
            assertThat(row.get("sku_no")).isNull();
            assertThat(row.get("fulfillment_ref")).isNull();
        });
    }

    /**
     * Q3 方案 A（TDD-餐饮域迁移新库 §8）：预占不再锁门店策略行，行业事务锁着它也不等；
     * 与预占同时设的估清不计入这一单（等同于估清之前下的单），之后的预占照常被估清挡住。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
    void admissionDoesNotWaitForTheStorePolicyLockAndLaterAdmissionsSeeANewStop() {
        run(c -> {
            try (var workers = Executors.newSingleThreadExecutor(); var connection = c.fixture.source().getConnection()) {
                connection.setAutoCommit(false);
                try (var statement = connection.prepareStatement("SELECT id FROM ind_store_policy WHERE entity_no='E' AND store_no='A' ORDER BY policy_no FOR UPDATE"); var rows = statement.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
                assertThat(workers.submit(() -> { reserve(c, "B", "1"); return true; }).get(5, TimeUnit.SECONDS)).isTrue();
                try (var statement = connection.prepareStatement("INSERT INTO prd_sales_quota(tenant_no,entity_no,"
                        + "restriction_no,store_no,sku_no,mode,reserved_qty,consumed_qty,starts_at,status,reason) "
                        + "VALUES('MAIN','E','NEW_STOP','A','SKU','SOLD_OUT',0,0,'2026-01-01 00:00:00','ACTIVE','test')")) {
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (Exception failure) { throw new IllegalStateException(failure); }
            assertThatThrownBy(() -> reserve(c, "C", "1")).isInstanceOfSatisfying(BizException.class,
                    conflict -> assertThat(conflict.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM prd_stock_lock", Integer.class)).isZero();
        });
    }
}
