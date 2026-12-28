package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.config.ModuleDataSources;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 在独立行业库上检查跨批排序、空关联与每批往返数。计时只报实测值，避免把机器负载写进断言。 */
class BeautyBatchReadIT extends BeautyExecutionFixture {
    void seedBoard() throws Exception {
        initialize();
        appointment("AP", "S");
        BookingSeed.staff(sql, 1);
        seed("bty_appointment_item", "appointment_no", "AP", "appointment_item_no", "I", "sku_no", "SKU",
                "execution_snapshot", "{\"goodsNo\":\"G\"}", "status", "ACTIVE");
        seed("rsv_booking", "hold_no", "HOLD", "store_no", "S", "source_type", "APPOINTMENT", "source_no", "AP",
                "status", "CONFIRMED");
        sql.update("""
                INSERT INTO rsv_booking_segment (entity_no,segment_no,occupation_no,logical_demand_no,
                  resource_no,source_group_ref,role_slot,qty,qualification_json,actual_start_at,expected_end_at)
                WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<400)
                SELECT 'E',n,'HOLD',n,'R1',CONCAT(IF(n>350,'I','MISSING'),':',n),'MAIN',1,'{}',?,?
                FROM seq
                """, T0, T0.plusMinutes(20));
        sql.update("""
                INSERT INTO rsv_booking_unit (entity_no,unit_no,hold_no,store_no,resource_no,bucket_no,
                  start_at,end_at,qty,source_line_ref,status)
                SELECT 'E',segment_no,'HOLD','S','R1',segment_no,actual_start_at,expected_end_at,qty,
                  source_group_ref,'HELD' FROM rsv_booking_segment
                """);
        // 有效技师与项目，但已找不到对应预约。预计结束更晚，整批排在有效候选之前。
        sql.update("""
                INSERT INTO rsv_booking_segment (entity_no,segment_no,occupation_no,logical_demand_no,
                  resource_no,source_group_ref,role_slot,qty,qualification_json,actual_start_at,expected_end_at)
                SELECT 'E',CONCAT('lost',segment_no),'LOST',logical_demand_no,'R1','I:1','MAIN',1,'{}',?,?
                FROM rsv_booking_segment LIMIT 70
                """, T0, T0.plusMinutes(21));
    }

    @Test
    void spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage() throws Exception {
        seedBoard();
        runner().run(context -> {
            var units = context.getBean(BookingMappers.UnitMapper.class);
            var segments = context.getBean(BookingMappers.SegmentMapper.class);
            Runnable read = () -> {
                var board = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1));
                var held = board.held();
                var used = board.used();
                var overdue = segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 40);
                assertThat(held).hasSize(400).filteredOn(span -> span.skuNo() == null).hasSize(350);
                assertThat(used).hasSize(400).filteredOn(span -> "SKU".equals(span.skuNo())).hasSize(50);
                assertThat(overdue).hasSize(40).allMatch(span -> "I".equals(span.itemNo())
                        && "G".equals(span.goodsNo()) && "P1".equals(span.personnelNo()));
            };
            int queries = StoreSaleFixture.queries(context, read);
            timing("400 held + 400 used + 40 overdue", queries, read);
            assertThat(queries).isLessThanOrEqualTo(3);
            var board = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1));
            assertThat(StoreSaleFixture.queries(context, () -> {
                units.selectHeldForExceptions("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1));
                segments.selectRunning("MAIN", "E", "S", List.of("R1"), T0.plusMinutes(1));
            })).isEqualTo(3);
            var cached = Map.of("R1", "P1");
            assertThat(StoreSaleFixture.queries(context, () -> {
                var next = units.selectHeldForOverrun("MAIN", "E", "S", cached, T0, T0.plusHours(1));
                assertThat(next).usingRecursiveFieldByFieldElementComparatorIgnoringFields("skuNo")
                        .containsExactlyInAnyOrderElementsOf(board.held());
            })).isOne();
            assertThat(units.selectHeldForOverrun("MAIN", "E", "T", cached, T0, T0.plusHours(1))).isEmpty();
            assertThat(units.selectHeldForOverrun("MAIN", "E", "S", Map.of(), T0, T0.plusHours(1))).isEmpty();
            assertThat(units.selectHeldForExceptions("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1)))
                    .usingRecursiveFieldByFieldElementComparatorIgnoringFields("skuNo")
                    .containsExactlyInAnyOrderElementsOf(board.held());
            assertThat(segments.selectRunning("MAIN", "E", "S", List.of("R1"), T0.plusMinutes(1)))
                    .containsExactlyInAnyOrderElementsOf(board.used().stream()
                            .map(row -> new BookingMappers.SegmentMapper.RunningSpan(row.appointmentNo(),
                                    row.resourceNo(), row.qty(), row.actualStartAt(), row.expectedEndAt())).toList());
            // 正在使用的段按占用号聚合后仍要核对门店、开始时间和来源状态。
            assertThat(segments.selectRunning("MAIN", "E", "T", List.of("R1"), T0.plusMinutes(1))).isEmpty();
            assertThat(segments.selectRunning("MAIN", "E", "S", List.of("R1"), T0)).isEmpty();
            assertThat(segments.selectOverdueSpans("MAIN", T0.plusMinutes(20), T0.plusHours(1), 40)).isEmpty();
            assertThat(segments.selectOverdueSpans("MAIN", T0, T0.plusMinutes(20), 40)).hasSize(40);
            afterFirstQuery(context, () -> sql.update("UPDATE bty_appointment SET deleted=1"));
            var snapshot = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1));
            assertThat(snapshot.held()).hasSize(400);
            assertThat(snapshot.used()).hasSize(400);
            var removed = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1));
            assertThat(removed.held()).isEmpty();
            assertThat(removed.used()).isEmpty();
            sql.update("UPDATE bty_appointment SET deleted=0");
            assertThat(units.selectBoardSpans("OTHER", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1)).held())
                    .isEmpty();
            assertThat(units.selectBoardSpans("MAIN", "OTHER", "S", Map.of("R1", "P1"), T0, T0.plusHours(1)).used())
                    .isEmpty();
            sql.update("UPDATE rsv_resource SET personnel_no='P2'");
            assertThat(segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 60))
                    .hasSize(50).allMatch(span -> "P2".equals(span.personnelNo()));
            sql.update("UPDATE rsv_booking SET deleted=1");
            assertThat(segments.selectRunning("MAIN", "E", "S", List.of("R1"), T0.plusMinutes(1))).isEmpty();
            assertThat(segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 1)).isEmpty();
            assertThat(units.selectHeldForExceptions("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1)))
                    .hasSize(400);
            assertThat(units.selectHeldForOverrun("MAIN", "E", "S", Map.of("R1", "P2"), T0, T0.plusHours(1)))
                    .hasSize(400).allMatch(span -> "P2".equals(span.personnelNo()));
            sql.update("UPDATE rsv_booking SET deleted=0,source_no='OTHER'");
            assertThat(units.selectHeldForExceptions("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1)))
                    .isEmpty();
            sql.update("UPDATE rsv_booking SET source_no='AP'");
            sql.update("UPDATE rsv_booking_unit SET released_at=?", T0);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE released_at IS NULL", Integer.class))
                    .isZero();
            sql.update("UPDATE rsv_booking_segment SET actual_end_at=?", T0.plusHours(1));
            assertThat(sql.queryForObject("""
                    SELECT COUNT(*) FROM rsv_booking_segment
                    WHERE source_appointment_no IS NOT NULL OR resource_personnel_no IS NOT NULL
                    """, Integer.class)).isZero();
            sql.update("UPDATE rsv_resource SET personnel_no='P3'");
            sql.update("UPDATE rsv_booking_segment SET actual_end_at=NULL WHERE occupation_no='HOLD'");
            assertThat(segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 60))
                    .hasSize(50).allMatch(span -> "P3".equals(span.personnelNo()));
            sql.update("UPDATE rsv_booking_segment SET tenant_no='OTHER'");
            assertThat(segments.selectOverdueSpans("OTHER", T0, T0.plusHours(1), 1)).isEmpty();
            assertThat(sql.queryForObject("""
                    SELECT COUNT(*) FROM rsv_booking_segment
                    WHERE source_appointment_no IS NOT NULL OR resource_personnel_no IS NOT NULL
                    """, Integer.class)).isZero();
        });
    }

    @Test
    void boardKeepsBothResourcesForTheSameItemAndTime() throws Exception {
        seedBoard();
        BookingSeed.technician(sql, 2);
        sql.update("UPDATE rsv_booking_segment SET resource_no='R2' WHERE segment_no IN ('351','352')");
        sql.update("UPDATE rsv_booking_unit SET resource_no='R2' WHERE bucket_no IN ('351','352')");
        runner().run(context -> {
            var units = context.getBean(BookingMappers.UnitMapper.class);
            var held = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1", "R2", "P2"), T0, T0.plusHours(1)).held();
            var roster = new java.util.HashMap<String, String>();
            roster.put("R1", null);
            roster.put("R2", "CHANGED");
            var next = units.selectBoardSpans("MAIN", "E", "S", roster, T0, T0.plusHours(1));
            assertThat(next.used()).filteredOn(row -> "R2".equals(row.resourceNo())).hasSize(2);
            var alone = units.selectBoardSpans("MAIN", "E", "S", Map.of("R2", "CHANGED"), T0, T0.plusHours(1));
            assertThat(alone.used()).hasSize(2).allMatch(row -> "R2".equals(row.resourceNo()));
            assertThat(alone.held()).hasSize(2).allMatch(row -> "R2".equals(row.resourceNo()));
            assertThat(next.held()).filteredOn(row -> "R1".equals(row.resourceNo())).hasSize(398)
                    .allMatch(row -> row.personnelNo() == null);
            assertThat(next.held()).filteredOn(row -> "R2".equals(row.resourceNo())).hasSize(2)
                    .allMatch(row -> "CHANGED".equals(row.personnelNo()));
            assertThat(held).hasSize(400);
            assertThat(held).filteredOn(row -> "R2".equals(row.resourceNo())).hasSize(2)
                    .allMatch(row -> "P2".equals(row.personnelNo()) && "SKU".equals(row.skuNo()));
            assertThat(held).filteredOn(row -> "R1".equals(row.resourceNo())).hasSize(398)
                    .allMatch(row -> "P1".equals(row.personnelNo()));
        });
    }

    void seedPaid() throws Exception {
        initialize();
        workOrder("W", "S");
        workOrder("OLD", "S");
        sql.update("UPDATE bty_work_order SET deleted=1 WHERE work_order_no='OLD'");
        sql.update("""
                INSERT INTO bty_service_task (entity_no,task_no,work_order_no,scope_revision,sku_no,
                  definition_version_no,qty,done_qty,voided_qty,uom,status,binding_revision,execution_snapshot)
                WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<400)
                SELECT 'E',n,IF(n>350,'W','OLD'),1,'SKU','DV',2,0,0,'COUNT','PENDING',1,'{}' FROM seq
                """);
        sql.update("""
                INSERT INTO bty_service_submission (entity_no,store_no,submission_no,work_order_no,action,
                  request_key_hash,payload_hash,status,frozen_command,trade_state,trade_observed_at)
                SELECT 'E','S',task_no,work_order_no,'STORE_SALE',LPAD(task_no,64,'0'),REPEAT('p',64),
                  'BOUND','{}','PAID',? FROM bty_service_task ORDER BY id
                """, T0);
        sql.update("""
                INSERT INTO bty_trade_binding (entity_no,binding_no,submission_no,task_no,binding_revision,
                  source_kind,source_no,source_line_ref,qty,uom,guard_no,admission_kind)
                SELECT 'E',CONCAT(task_no,k),task_no,task_no,1,'STORE_ORDER',task_no,k,1,'COUNT','G','STORE_SALE'
                FROM bty_service_task CROSS JOIN (SELECT 'a' k UNION ALL SELECT 'b') refs
                """);
    }

    @Test
    void dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources() throws Exception {
        seedPaid();
        runner().run(context -> {
            var submissions = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
            var bindings = context.getBean(BeautyMappers.TradeBindingMapper.class);
            Runnable read = () -> {
                var paid = submissions.selectPaidRecheckDue(T0, T0, T0, 30);
                assertThat(paid).hasSize(30).extracting(BtyServiceSubmission::getSubmissionNo)
                        .doesNotHaveDuplicates().startsWith("351", "352").endsWith("380");
                assertThat(bindings.selectCurrentForWorkOrder("E", "S", "W")).hasSize(100);
            };
            int queries = StoreSaleFixture.queries(context, read);
            timing("400 paid + 100 bindings", queries, read);
            assertThat(queries).isEqualTo(2);
            assertThat(bindings.selectCurrentForWorkOrder("E", "OTHER", "W")).isEmpty();
            assertThat(bindings.selectCurrentForWorkOrder("OTHER", "S", "W")).isEmpty();
            afterFirstQuery(context, () -> sql.update("UPDATE bty_service_task SET binding_revision=2"));
            assertThat(bindings.selectCurrentForWorkOrder("E", "S", "W")).hasSize(100);
            assertThat(bindings.selectCurrentForWorkOrder("E", "S", "W")).isEmpty();
            sql.update("UPDATE bty_service_task SET binding_revision=1");
            assertThat(submissions.selectPaidRecheckDue(T0, T0, T0, 101)).isEmpty();
            assertThat(bindings.selectByTaskRevisions("E", "S", List.of("1", "351"), 1)).hasSize(2);
            sql.update("UPDATE bty_service_task SET status='VOIDED',voided_qty=qty");
            sql.update("UPDATE bty_service_submission SET trade_observed_at=NULL WHERE submission_no='400'");
            var refund = submissions.selectRefundUnsettled("E", "S", null, T0, 10);
            assertThat(refund).hasSize(10).extracting(BtyServiceSubmission::getSubmissionNo)
                    .doesNotHaveDuplicates().startsWith("400", "351").endsWith("359");
            assertThat(submissions.selectRefundUnsettled("E", "OTHER", null, T0, 10)).isEmpty();
            // 恢复前 350 项的父单，最后一批空观察时刻的 400 必须排在第一批 1 之前。
            sql.update("UPDATE bty_work_order SET deleted=0 WHERE work_order_no='OLD'");
            assertThat(submissions.selectRefundUnsettled("E", "S", null, T0, 2))
                    .extracting(BtyServiceSubmission::getSubmissionNo).containsExactly("400", "1");
            assertThat(submissions.selectRefundUnsettled(null, null, T0, T0, 2))
                    .extracting(BtyServiceSubmission::getSubmissionNo).containsExactly("1", "2");
        });
    }

    @Test
    void paidRefillsPastTwoInvalidBatchesWithoutTouchingCallerTransaction() throws Exception {
        seedPaid();
        sql.update("UPDATE bty_work_order SET deleted=0 WHERE work_order_no='OLD'");
        sql.update("UPDATE bty_service_task SET binding_revision=2 WHERE id<=250");
        var handle = database.industryHandle();
        var jdbc = new JdbcTemplate(handle);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(handle));
        runner().run(context -> {
            var mapper = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
            tx.executeWithoutResult(status -> {
                jdbc.update("UPDATE bty_work_order SET scope_frozen=1 WHERE work_order_no='W'");
                assertThat(mapper.selectPaidRecheckDue(T0, T0, T0, 100))
                        .hasSize(100).extracting(BtyServiceSubmission::getSubmissionNo)
                        .startsWith("251").endsWith("350").doesNotHaveDuplicates();
                status.setRollbackOnly();
            });
            assertThat(jdbc.queryForObject("SELECT scope_frozen+0 FROM bty_work_order WHERE work_order_no='W'",
                    Integer.class)).isZero();
        });
    }

    @Test
    void readersSeeTheWholeOrderChangeOnlyAfterCommit() throws Exception {
        seedPaid();
        var handle = database.industryHandle();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(handle));
        var jdbc = new JdbcTemplate(handle);
        runner().run(context -> {
            var bindings = context.getBean(BeautyMappers.TradeBindingMapper.class);
            var submissions = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
            for (boolean rollback : List.of(true, false)) {
                tx.executeWithoutResult(status -> {
                    jdbc.update("UPDATE bty_work_order SET deleted=1 WHERE work_order_no='W'");
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bty_work_order WHERE deleted=0",
                            Integer.class)).isZero();
                    assertThat(bindings.selectCurrentForWorkOrder("E", "S", "W")).hasSize(100);
                    assertThat(submissions.selectPaidRecheckDue(T0, T0, T0, 30)).hasSize(30);
                    if (rollback) status.setRollbackOnly();
                });
                assertThat(bindings.selectCurrentForWorkOrder("E", "S", "W")).hasSize(rollback ? 100 : 0);
                assertThat(submissions.selectPaidRecheckDue(T0, T0, T0, 30)).hasSize(rollback ? 30 : 0);
            }
        });
    }

    @Test
    void submissionFollowsParentScopeAndPreservesAudit() throws Exception {
        initialize();
        seed("bty_service_submission", "submission_no", "SUB", "appointment_no", "AP", "store_no", "S",
                "action", "APPOINTMENT_PREPAY", "status", "BOUND", "request_key_hash", "a".repeat(64),
                "payload_hash", "b".repeat(64), "frozen_command", "{}", "trade_state", "PAID", "trade_observed_at", T0);
        runner().run(context -> {
            var mapper = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
            Runnable absent = () -> assertThat(mapper.selectPaidRecheckDue(T0, T0, T0, 30)).isEmpty();
            Runnable present = () -> assertThat(mapper.selectPaidRecheckDue(T0, T0, T0, 30))
                    .extracting(BtyServiceSubmission::getSubmissionNo).containsExactly("SUB");
            absent.run();
            appointment("AP", "S");
            present.run();
            assertThat(mapper.selectPaidRecheckDue(T0.minusNanos(1_000), T0, T0, 30)).isEmpty();
            sql.update("UPDATE bty_appointment SET deleted=1");
            absent.run();
            sql.update("UPDATE bty_appointment SET deleted=0");
            present.run();
            assertThat(mapper.selectPaidRecheckDue(T0, T0, T0.minusSeconds(1), 30)).isEmpty();
            workOrder("W", "S");
            sql.update("UPDATE bty_work_order SET appointment_no='AP'");
            assertThat(mapper.selectPaidRecheckDue(T0, T0, T0.minusSeconds(1), 30)).hasSize(1);
            sql.update("UPDATE bty_work_order SET store_no='S2'");
            assertThat(mapper.selectPaidRecheckDue(T0, T0, T0.minusSeconds(1), 30)).isEmpty();
            sql.update("UPDATE bty_work_order SET store_no='S',scope_frozen=1");
            assertThat(mapper.selectPaidRecheckDue(T0, T0, T0.minusSeconds(1), 30)).isEmpty();
            sql.update("UPDATE bty_service_submission SET work_order_no='W',updated_at=?", T0);
            absent.run();
            sql.update("UPDATE bty_work_order SET scope_frozen=0");
            absent.run(); // 已挂工单但没有待开工的当前绑定
            sql.update("UPDATE bty_service_submission SET work_order_no=NULL,entity_no='OTHER',updated_at=?", T0);
            absent.run();
            sql.update("UPDATE bty_service_submission SET entity_no='E',tenant_no='OTHER',updated_at=?", T0);
            absent.run();
            sql.update("UPDATE bty_service_submission SET tenant_no='MAIN',updated_at=?", T0);
            present.run();
            sql.update("DELETE FROM bty_appointment");
            present.run();
            sql.update("UPDATE bty_work_order SET status='VOIDED',scope_frozen=1");
            absent.run();
            sql.update("DELETE FROM bty_work_order");
            absent.run();
            var audit = sql.queryForMap("SELECT updated_at,version FROM bty_service_submission");
            assertThat(audit.get("updated_at")).isEqualTo(T0);
            assertThat(((Number) audit.get("version")).longValue()).isZero();
        });
    }

    /** 第一次 SELECT 完成后用独立连接提交，不能在同一批结果里拼接两个版本。 */
    private static void afterFirstQuery(ApplicationContext context, Runnable write) {
        var interceptor = new ConcurrentWrite();
        interceptor.next.set(write);
        context.getBean(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY, SqlSessionFactory.class).getConfiguration()
                .addInterceptor(interceptor);
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    static final class ConcurrentWrite implements Interceptor {
        private final AtomicReference<Runnable> next = new AtomicReference<>();

        @Override
        public Object intercept(Invocation call) throws Throwable {
            var rows = call.proceed();
            var write = next.getAndSet(null);
            if (write != null) {
                CompletableFuture.runAsync(write).join();
            }
            return rows;
        }
    }

    private static void timing(String scenario, int queries, Runnable read) {
        long[] elapsed = new long[11];
        for (int i = 0; i < elapsed.length; i++) {
            long start = System.nanoTime();
            read.run();
            elapsed[i] = System.nanoTime() - start;
        }
        Arrays.sort(elapsed);
        System.out.printf("Beauty timings %s queries=%d median=%.2fms%n", scenario, queries, elapsed[5] / 1e6);
    }
}
