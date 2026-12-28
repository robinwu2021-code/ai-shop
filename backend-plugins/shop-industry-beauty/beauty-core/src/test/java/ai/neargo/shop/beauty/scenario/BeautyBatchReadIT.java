package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 在独立行业库上检查跨批排序、空关联与每批往返数。计时只报实测值，避免把机器负载写进断言。 */
class BeautyBatchReadIT extends BeautyExecutionFixture {
    @Test
    void spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage() throws Exception {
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
        runner().run(context -> {
            var units = context.getBean(BookingMappers.UnitMapper.class);
            var segments = context.getBean(BookingMappers.SegmentMapper.class);
            Runnable read = () -> {
                var held = units.selectHeldSpans("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1));
                var used = segments.selectUsedSpans("MAIN", "E", "S", List.of("R1"), T0, T0.plusHours(1));
                var overdue = segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 40);
                assertThat(held).hasSize(400).filteredOn(span -> span.skuNo() == null).hasSize(350);
                assertThat(used).hasSize(400).filteredOn(span -> "SKU".equals(span.skuNo())).hasSize(50);
                assertThat(overdue).hasSize(40).allMatch(span -> "I".equals(span.itemNo())
                        && "G".equals(span.goodsNo()) && "P1".equals(span.personnelNo()));
            };
            int queries = StoreSaleFixture.queries(context, read);
            timing("400 held + 400 used + 40 overdue", queries, read);
            assertThat(queries).isLessThanOrEqualTo(9);
        });
    }

    @Test
    void dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources() throws Exception {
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
            assertThat(queries).isLessThanOrEqualTo(6);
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
