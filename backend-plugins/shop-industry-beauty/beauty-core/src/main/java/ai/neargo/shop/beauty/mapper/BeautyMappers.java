package ai.neargo.shop.beauty.mapper;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyArrivalChallenge;
import ai.neargo.shop.beauty.entity.BtyCustomerAllergy;
import ai.neargo.shop.beauty.entity.BtyGuestClaimReceipt;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.entity.BtyServiceAftersale;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceStep;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.entity.BtyStorePolicyVersion;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.entity.BtyWorkOrderPass;
import ai.neargo.shop.beauty.entity.BtyItemProposal;
import ai.neargo.shop.beauty.entity.IndGuestRegistration;
import ai.neargo.shop.beauty.entity.BtyWorkOrderContext;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.ModuleDataSources;
import org.apache.ibatis.annotations.MapKey;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Contains only implemented persistence slices; immutable version rows are appended, never republished in place. */
public final class BeautyMappers {
    private BeautyMappers() {
    }

    /**
     * 门店政策头在行业共用表 {@code ind_store_policy}，只碰 {@code industry_code='BEAUTY'} 的行；首次创建由
     * 「门店 + 行业」唯一键仲裁。
     */
    public interface StorePolicyMapper extends IndustryTableMapper<BtyStorePolicy> {
        @Select(
                """
                SELECT * FROM ind_store_policy
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND industry_code='BEAUTY' AND policy_no=#{policyNo} AND deleted=0
                FOR UPDATE
                """)
        BtyStorePolicy selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("policyNo") String policyNo);

        /**
         * Publishes only an existing version of this head; zero affected rows is a caller-visible
         * conflict.
         */
        @Update(
                """
                UPDATE ind_store_policy
                SET current_policy_version_no=#{policyVersionNo}, version=version+1,
                    updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND industry_code='BEAUTY'
                  AND policy_no=#{policyNo} AND version=#{expectedVersion} AND deleted=0
                  AND status IN ('${@ai.neargo.shop.beauty.entity.BtyStorePolicy@ACTIVE}', '${@ai.neargo.shop.beauty.entity.BtyStorePolicy@INACTIVE}')
                  AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                  AND EXISTS (SELECT 1 FROM ind_config_revision v
                    WHERE v.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND v.entity_no=#{entityNo} AND v.config_kind='STORE_POLICY'
                      AND v.policy_no=#{policyNo}
                      AND v.policy_version_no=#{policyVersionNo} AND v.deleted=0)
                """)
        int switchCurrentVersion(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("policyNo") String policyNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("policyVersionNo") String policyVersionNo,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 门店能力跟着政策发布一起改；调用者已锁住这一行。 */
        @Update(
                """
                UPDATE ind_store_policy SET capabilities=#{capabilities}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND industry_code='BEAUTY' AND policy_no=#{policyNo} AND deleted=0
                """)
        int updateCapabilities(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("policyNo") String policyNo,
                @Param("capabilities") String capabilities);
    }

    /**
     * 政策版本在行业配置修订表 {@code ind_config_revision}（{@code config_kind='STORE_POLICY'}）；只追加、按范围读。
     */
    public interface StorePolicyVersionMapper extends IndustryTableMapper<BtyStorePolicyVersion> {
    }


    /** 预约单；业务事务先锁预约根，再处理项目及安排历史。 */
    public interface AppointmentMapper extends IndustryTableMapper<BtyAppointment> {
        /**
         * 各店快要开始、还没到店的预约，晚开始的在前；这一版安排在 {@code settledBefore} 之后才定的不算，确认通知刚发过。
         * 没有顾客号的（散客）不算。时刻都是 UTC。
         */
        @Select(
                """
                SELECT a.* FROM bty_appointment a
                JOIN bty_appointment_revision r ON r.tenant_no=a.tenant_no AND r.entity_no=a.entity_no
                  AND r.appointment_no=a.appointment_no AND r.arrangement_revision=a.current_revision AND r.deleted=0
                  AND r.updated_at<=#{settledBefore}
                WHERE a.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND a.deleted=0
                  AND a.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}'
                  AND a.customer_ref IS NOT NULL AND a.start_at>#{from} AND a.start_at<=#{to}
                ORDER BY a.start_at DESC, a.id DESC LIMIT #{limit}
                """)
        List<BtyAppointment> selectStarting(
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to,
                @Param("settledBefore") LocalDateTime settledBefore,
                @Param("limit") int limit);

        /** 报表（BAPI-119）：窗口内按状态计数；start_at 以 UTC 存。到过店再撤的算到店，不算取消。 */
        @Select(
                """
                SELECT CASE WHEN status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CANCELLED}' AND checked_in_at IS NOT NULL
                THEN '${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}' ELSE status END AS status, COUNT(*) AS n FROM bty_appointment
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND start_at>=#{from} AND start_at<#{to}
                GROUP BY 1
                """)
        java.util.List<java.util.Map<String, Object>> reportStatusCounts(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to);

        /** 报表：到店预约的项目按规格计数，前 5 */
        @Select(
                """
                SELECT i.sku_no AS sku_no, COUNT(*) AS n
                FROM bty_appointment ap
                JOIN bty_appointment_item i ON i.tenant_no=ap.tenant_no AND i.entity_no=ap.entity_no
                  AND i.appointment_no=ap.appointment_no AND i.deleted=0
                WHERE ap.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND ap.entity_no=#{entityNo} AND ap.store_no=#{storeNo} AND ap.deleted=0
                AND ap.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}','${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}','${@ai.neargo.shop.beauty.entity.BtyAppointment@COMPLETED}') AND ap.start_at>=#{from} AND ap.start_at<#{to}
                GROUP BY i.sku_no ORDER BY n DESC, i.sku_no LIMIT 5
                """)
        java.util.List<java.util.Map<String, Object>> reportTopServices(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to);

        /**
         * 一天的概览（TDD-美业当日概览与服务历史）：预约按开始时间算当天，来客按到店时间算当天。到店不会晚于预约结束，
         * 所以按开始时间往前多看一天就够，走 {@code idx_bty_appointment_1}。预约要到关单才是 {@code COMPLETED}，
         * 做没做完看服务单。
         */
        @Select(
                """
                SELECT
                  COUNT(CASE WHEN ap.start_at>=#{from} AND ap.start_at<#{to} AND ap.status NOT IN
                    ('${@ai.neargo.shop.beauty.entity.BtyAppointment@HELD}','${@ai.neargo.shop.beauty.entity.BtyAppointment@CANCELLED}') THEN 1 END) AS booked,
                  COUNT(CASE WHEN ap.start_at>=#{from} AND ap.start_at<#{to}
                    AND ap.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}' THEN 1 END) AS expected,
                  COUNT(CASE WHEN ap.checked_in_at>=#{from} AND ap.checked_in_at<#{to} THEN 1 END) AS visitors,
                  COUNT(CASE WHEN ap.checked_in_at>=#{from} AND ap.checked_in_at<#{to}
                    AND ap.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}' THEN 1 END) AS waiting,
                  COUNT(CASE WHEN ap.checked_in_at>=#{from} AND ap.checked_in_at<#{to}
                    AND ap.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}'
                    AND (w.status IS NULL OR w.status<>'${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') THEN 1 END) AS in_service,
                  COUNT(CASE WHEN ap.checked_in_at>=#{from} AND ap.checked_in_at<#{to}
                    AND (ap.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@COMPLETED}'
                    OR ap.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}' AND w.status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') THEN 1 END) AS finished
                FROM bty_appointment ap LEFT JOIN bty_work_order w ON w.tenant_no=ap.tenant_no
                  AND w.entity_no=ap.entity_no AND w.work_order_no=ap.work_order_no AND w.deleted=0
                WHERE ap.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND ap.entity_no=#{entityNo} AND ap.store_no=#{storeNo}
                AND ap.deleted=0 AND ap.start_at>=#{from} - INTERVAL 1 DAY
                """)
        DayCounts selectDayCounts(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to);

        record DayCounts(long booked, long expected, long visitors, long waiting, long inService, long finished) {}

        /** Conversion advances the revision and records the work order number; execution still has not started. */
        @Update(
                """
                UPDATE bty_appointment SET version=version+1,work_order_no=#{workOrderNo},
                  updated_by=#{actorNo},updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                AND appointment_no=#{appointmentNo} AND deleted=0 AND version=#{expectedVersion}
                AND status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}' AND checked_in_at IS NOT NULL
                AND work_order_no IS NULL AND #{workOrderNo} IS NOT NULL
                """)
        int markWorkOrderOpened(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 撤销开单标记：走入单在两步之间越过服务开始时间时，预约回到「未开单」，交给重新排期。 */
        @Update(
                """
                UPDATE bty_appointment SET version=version+1,work_order_no=NULL,updated_by=#{actorNo},updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                AND appointment_no=#{appointmentNo} AND deleted=0 AND work_order_no=#{workOrderNo}
                """)
        int releaseWorkOrderClaim(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** Existing order roots forbid reception replacement even before actual task execution; read from the appointment (V9.1). */
        @Select(
                """
                SELECT COUNT(*) FROM bty_appointment WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND appointment_no=#{appointmentNo} AND deleted=0
                AND work_order_no IS NOT NULL
                """)
        long countWorkOrders(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /** 显式父链范围读取；不会按当前人员反推历史安排。 */
        @Select(
                """
                SELECT * FROM bty_appointment WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND
                store_no=#{storeNo} AND deleted=0 AND appointment_no=#{appointmentNo} FOR UPDATE
                """)
        BtyAppointment selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_appointment SET status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}', checked_in_at=#{checkedInAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0 AND
                appointment_no=#{appointmentNo} AND version=#{expectedVersion}
                AND status=#{expectedStatus} AND status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}' AND checked_in_at IS NULL
                AND #{checkedInAt} IS NOT NULL AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND
                #{updatedAt} IS NOT NULL
                """)
        int markArrived(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedStatus") String expectedStatus,
                @Param("checkedInAt") LocalDateTime checkedInAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 预约随工单推进（TDD-美业服务执行开工完工 §2.2）：到店 → 服务中 → 已完成；只认这张工单。 */
        @Update(
                """
                UPDATE bty_appointment SET status=#{targetStatus}, version=version+1, updated_by=#{actorNo},
                updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND appointment_no=#{appointmentNo} AND work_order_no=#{workOrderNo}
                AND ((status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}') OR (status='${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyAppointment@COMPLETED}'))
                """)
        int advanceService(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("targetStatus") String targetStatus,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }


    /** 预约项目行；写入前由业务事务锁定已授权预约根。 */
    public interface AppointmentItemMapper extends IndustryTableMapper<BtyAppointmentItem> {
        /** 预约当前已确认的内容全部取消：新一版生效前（被取代）、取消或爽约释放后（美业-预约功能 Y5）。 */
        @Update("UPDATE bty_appointment_item SET status='${@ai.neargo.shop.beauty.entity.BtyAppointmentItem@CANCELLED}' WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}"
                + " AND appointment_no=#{appointmentNo} AND status='${@ai.neargo.shop.beauty.entity.BtyAppointmentItem@CONFIRMED}' AND deleted=0")
        int cancelConfirmed(@Param("entityNo") String entityNo, @Param("appointmentNo") String appointmentNo);

        /** 未完成的预约在这个资源上要做的项目（商品号）；占用单元的来源行以预约项号开头。 */
        @Select("""
                SELECT DISTINCT JSON_UNQUOTE(JSON_EXTRACT(i.execution_snapshot,'$.goodsNo')) FROM rsv_booking_unit u
                JOIN bty_appointment_item i ON i.tenant_no=u.tenant_no AND i.entity_no=u.entity_no
                AND i.appointment_item_no=SUBSTRING_INDEX(u.source_line_ref,':',1) AND i.deleted=0
                WHERE u.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND u.entity_no=#{entityNo}
                AND u.resource_no=#{resourceNo} AND u.status IN ('${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@HELD}','${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}') AND u.end_at>#{since}
                AND u.deleted=0
                """)
        List<String> liveGoods(@Param("entityNo") String entityNo, @Param("resourceNo") String resourceNo,
                @Param("since") LocalDateTime since);
    }

    /** 服务工单；调用者在本域短事务按根→任务→子行锁序操作。 */
    public interface WorkOrderMapper extends IndustryTableMapper<BtyWorkOrder> {
        /** 工单上下文（B-3 并入工单行）；旧工单或查不到时为 null，原「按范围查上下文行」的语义。 */
        default BtyWorkOrderContext selectContext(String entityNo, String storeNo, String workOrderNo) {
            return BtyWorkOrderContext.of(selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<BtyWorkOrder>lambdaQuery().eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO)
                    .eq(BtyWorkOrder::getEntityNo, entityNo).eq(BtyWorkOrder::getStoreNo, storeNo)
                    .eq(BtyWorkOrder::getWorkOrderNo, workOrderNo)));
        }

        /** 开单时写一次上下文；已有上下文的行不覆盖（原上下文表只插不改）。 */
        @Update(
                """
                UPDATE bty_work_order SET identity_kind=#{c.identityKind}, identity_ref=#{c.identityRef},
                  source_reception_operation_no=#{c.sourceReceptionOperationNo},
                  appointment_arrangement_revision=#{c.appointmentArrangementRevision}, frozen_scope=#{c.frozenScope}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{c.entityNo} AND store_no=#{c.storeNo}
                  AND work_order_no=#{c.workOrderNo} AND deleted=0 AND identity_kind IS NULL
                """)
        int attachContext(@Param("c") BtyWorkOrderContext context);

        /** Binding changes the aggregate revision but never silently changes its service scope. */
        @Update(
                """
                UPDATE bty_work_order SET version=version+1,updated_by=#{actorNo},updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND work_order_no=#{workOrderNo} AND deleted=0 AND version=#{expectedVersion}
                  AND scope_revision=#{expectedScopeRevision} AND scope_frozen=0 AND status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL})
                """)
        int touchSourceBinding(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedScopeRevision") long expectedScopeRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * Current scope is part of SQL authorization, including canonical root/context encoding.
         */
        @Select(
                """
                SELECT w.* FROM bty_work_order w WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo}
                AND w.store_no=#{storeNo} AND w.work_order_no=#{workOrderNo} AND w.deleted=0
                AND (w.identity_kind IS NULL
                  OR w.customer_ref=CONCAT(w.identity_kind,':',w.identity_ref))
                """)
        BtyWorkOrder selectScoped(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /** Strict original USER owner; local claim receipts alone never authorize GUEST reads. */
        @Select(
                """
                SELECT w.* FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.work_order_no=#{workOrderNo} AND w.deleted=0
                  AND w.customer_ref=CONCAT(w.identity_kind,':',w.identity_ref)
                  AND w.identity_kind='USER' AND w.identity_ref=#{userNo}
                """)
        BtyWorkOrder selectOwned(
                @Param("userNo") String userNo, @Param("workOrderNo") String workOrderNo);

        @Select(
"""
SELECT w.* FROM bty_work_order w
WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.work_order_no=#{workOrderNo} AND w.deleted=0
  AND w.customer_ref=CONCAT(w.identity_kind,':',w.identity_ref)
  AND w.identity_kind='GUEST' AND EXISTS (SELECT 1 FROM bty_guest_claim_receipt r
    WHERE r.tenant_no=w.tenant_no AND r.entity_no=w.entity_no AND r.store_no=w.store_no
    AND r.guest_no=w.identity_ref AND r.user_no=#{userNo} AND r.claim_revision=2
    AND r.owner_receipt_hash IS NOT NULL AND r.deleted=0)
""")
        BtyWorkOrder selectClaimedCandidate(
                @Param("userNo") String userNo, @Param("workOrderNo") String workOrderNo);

        /** Only consumed after exact live member-owner proof; no receipt grants access here. */
        @Select(
                """
                SELECT w.* FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                  AND w.work_order_no=#{workOrderNo} AND w.deleted=0
                  AND w.customer_ref=CONCAT(w.identity_kind,':',w.identity_ref)
                  AND w.identity_kind='GUEST' AND w.identity_ref=#{guestNo}
                """)
        BtyWorkOrder selectClaimed(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("guestNo") String guestNo,
                @Param("workOrderNo") String workOrderNo);

        /** 显式父链范围读取；不会按当前人员反推历史安排。 */
        @Select(
                """
                SELECT * FROM bty_work_order WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND
                store_no=#{storeNo} AND deleted=0 AND work_order_no=#{workOrderNo} FOR UPDATE
                """)
        BtyWorkOrder selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_work_order SET scope_frozen=1, version=version+1, updated_by=#{actorNo},
                updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0 AND
                work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND scope_revision=#{expectedScopeRevision} AND scope_frozen=0
                AND status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL},'${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int freezeScope(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedScopeRevision") long expectedScopeRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_work_order SET scope_revision=scope_revision+1, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0 AND
                work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND scope_revision=#{expectedScopeRevision} AND scope_frozen=0 AND status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL})
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int advanceScope(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedScopeRevision") long expectedScopeRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 第一个任务开工：工单进入服务中并记实际开始时间。 */
        @Update(
                """
                UPDATE bty_work_order SET status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@IN_SERVICE}', started_at=#{startedAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPEN}' AND scope_frozen=0 AND started_at IS NULL
                """)
        int markInService(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("startedAt") LocalDateTime startedAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 范围已冻结、任务全部完工或作废：工单进入服务完成并记完工时间（{@link #freezeScope} 之后）。 */
        @Update(
                """
                UPDATE bty_work_order SET status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}', finished_at=#{finishedAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@IN_SERVICE}' AND scope_frozen=1 AND started_at IS NOT NULL AND #{finishedAt}>=started_at
                AND NOT EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                AND t.work_order_no=#{workOrderNo} AND t.deleted=0 AND t.status NOT IN ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}'))
                """)
        int finishService(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("finishedAt") LocalDateTime finishedAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 从没开过工、任务全部作废：工单作废，同时冻结范围（与服务完成、关单一样，了结的工单范围不再变）。 */
        @Update(
                """
                UPDATE bty_work_order SET status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@VOIDED}', scope_frozen=1, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPEN}' AND scope_frozen=0 AND started_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                AND t.work_order_no=#{workOrderNo} AND t.deleted=0 AND t.status<>'${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}')
                """)
        int voidUnstarted(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 改随单买的商品，并记下这次的键与参数摘要；关了单、作废了的改不了。 */
        @Update(
                """
                UPDATE bty_work_order SET goods=#{goods}, action_key_hash=#{keyHash}, action_hash=#{requestHash},
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL},'${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}')
                """)
        int updateGoods(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("goods") String goods,
                @Param("keyHash") String keyHash,
                @Param("requestHash") String requestHash,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 记下这次关单的键与参数摘要（同键重放按它核对），与关单同一事务。 */
        @Update(
                """
                UPDATE bty_work_order SET action_key_hash=#{keyHash}, action_hash=#{requestHash}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                """)
        int stampAction(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("keyHash") String keyHash,
                @Param("requestHash") String requestHash,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。免费补做的那一项没有绑单，与
         * {@code RedoAppointments} 同一判断。
         */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                propagation = Propagation.MANDATORY)
        default int closeFrozenScope(String entityNo, String storeNo, String workOrderNo, long expectedVersion,
                long expectedScopeRevision, LocalDateTime closedAt, String actorNo, LocalDateTime updatedAt) {
            Integer redo = lockCloseRoot(entityNo, storeNo, workOrderNo, expectedVersion);
            if (redo == null || lockAllocations(entityNo, workOrderNo, redo).contains(0)
                    || lockParticipations(entityNo, workOrderNo, closedAt).contains(0)) {
                return 0;
            }
            return closeCheckedScope(entityNo, storeNo, workOrderNo, expectedVersion, expectedScopeRevision,
                    closedAt, actorNo, updatedAt);
        }

        /** 与服务侧相同的根→任务→子行锁序。补做单也要锁住，直到最后的范围、任务与步骤 CAS。 */
        @Select("""
                SELECT IF(r.id IS NULL,0,1) FROM bty_work_order w
                LEFT JOIN bty_service_aftersale r ON r.tenant_no=w.tenant_no AND r.entity_no=w.entity_no
                  AND r.redo_appointment_no=w.appointment_no AND r.deleted=0
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo}
                  AND w.store_no=#{storeNo} AND w.work_order_no=#{workOrderNo} AND w.deleted=0
                  AND w.version=#{expectedVersion} LIMIT 1 FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        Integer lockCloseRoot(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo, @Param("expectedVersion") long expectedVersion);

        /** 按任务合计当前绑定，缺行、混合单位和数量不齐都拒绝。补做只免首批任务。 */
        @Select("""
                SELECT IF(t.done_qty=0 OR (#{redo}=1
                    AND t.scope_revision=${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPENING_SCOPE})
                    OR (SUM(b.qty)=t.qty AND MIN(b.uom=t.uom)=1),1,0)
                FROM bty_service_task t LEFT JOIN bty_trade_binding b
                  ON b.tenant_no=t.tenant_no AND b.entity_no=t.entity_no AND b.task_no=t.task_no
                  AND b.binding_revision=t.binding_revision AND b.deleted=0
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                  AND t.work_order_no=#{workOrderNo} AND t.deleted=0 GROUP BY t.id FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<Integer> lockAllocations(@Param("entityNo") String entityNo, @Param("workOrderNo") String workOrderNo,
                @Param("redo") int redo);

        /** 锁定本工单的全部参与记录，避免校验后结束时间又被修改。 */
        @Select("""
                SELECT IF(p.ended_at IS NOT NULL AND p.ended_at<=#{closedAt},1,0)
                FROM bty_service_task t JOIN ind_assignment p
                  ON p.tenant_no=t.tenant_no AND p.entity_no=t.entity_no AND p.target_type='TASK'
                  AND p.target_no=t.task_no AND p.deleted=0
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                  AND t.work_order_no=#{workOrderNo} AND t.deleted=0 FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<Integer> lockParticipations(@Param("entityNo") String entityNo,
                @Param("workOrderNo") String workOrderNo, @Param("closedAt") LocalDateTime closedAt);

        @Update(
                """
                UPDATE bty_work_order SET status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@CLOSED}', closed_at=#{closedAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0 AND
                work_order_no=#{workOrderNo} AND version=#{expectedVersion}
                AND scope_revision=#{expectedScopeRevision} AND scope_frozen=1 AND status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}'
                AND finished_at IS NOT NULL AND #{closedAt}>=finished_at AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                AND EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                AND t.work_order_no=#{workOrderNo} AND t.deleted=0)
                AND NOT EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND
                t.entity_no=#{entityNo}
                AND t.work_order_no=#{workOrderNo} AND t.deleted=0
                AND (t.scope_revision>#{expectedScopeRevision} OR t.status NOT IN ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}')
                OR t.done_qty+t.voided_qty<>t.qty OR (t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}' AND (t.finished_at IS NULL OR t.done_qty<=0))
                OR (t.finished_at>bty_work_order.finished_at OR t.finished_at>#{closedAt})
                OR (t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}' AND (t.done_qty<>0 OR t.voided_qty<>t.qty))
                OR (t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}' AND NOT EXISTS (SELECT 1 FROM bty_service_step present_step
                WHERE present_step.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND present_step.entity_no=t.entity_no
                AND present_step.task_no=t.task_no AND present_step.deleted=0))
                OR (t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}' AND EXISTS (SELECT 1 FROM bty_service_step s WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'
                AND s.entity_no=t.entity_no AND s.task_no=t.task_no AND s.deleted=0 AND (s.status NOT IN
                (${@ai.neargo.shop.beauty.entity.BtyServiceStep@PASSED_SQL}) OR (s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@DONE}' AND s.finished_at IS NULL)
                OR s.finished_at>t.finished_at)))))
                """)
        int closeCheckedScope(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedScopeRevision") long expectedScopeRevision,
                @Param("closedAt") LocalDateTime closedAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }

    /** 可独立执行服务任务；调用者在本域短事务按根→任务→子行锁序操作。 */
    public interface ServiceTaskMapper extends IndustryTableMapper<BtyServiceTask> {
        @Select("""
                SELECT t.* FROM bty_service_task t JOIN bty_work_order w
                ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                AND w.store_no=#{storeNo} AND w.deleted=0 AND t.deleted=0
                AND t.status IN (${@ai.neargo.shop.beauty.entity.BtyServiceTask@UNFINISHED_SQL}) ORDER BY t.id
                """)
        List<BtyServiceTask> activeTasks(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo);

        /** 开单前的预检：这些预约明细上不能已经挂着任务（工单之外的孤儿任务视为冲突）。 */
        @Select(
                """
                <script>SELECT COUNT(*) FROM bty_service_task WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND deleted=0 AND appointment_item_no IN
                <foreach collection="items" item="item" open="(" separator="," close=")">#{item}</foreach></script>
                """)
        long countForAppointmentItems(
                @Param("entityNo") String entityNo,
                @Param("items") List<String> items);

        /** Parent scope is checked before exposing affected task references (industry store, ADR-068). */
        @Select(
                """
                SELECT t.task_no FROM bty_service_task t JOIN bty_work_order w
                ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.appointment_no=#{appointmentNo} AND w.deleted=0 AND t.deleted=0 ORDER BY t.id
                """)
        List<String> affectedTaskNos(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /**
         * Every child proves the complete live root and optional original appointment-item parent.
         */
        @Select(
                """
                SELECT t.* FROM bty_service_task t JOIN bty_work_order w
                  ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo} AND t.work_order_no=#{workOrderNo}
                  AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                  AND t.scope_revision>0 AND t.scope_revision<=w.scope_revision ORDER BY t.id
                """)
        List<BtyServiceTask> selectForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /** 显式父链范围读取；不会按当前人员反推历史安排。 */
        @Select(
                """
                SELECT t.* FROM bty_service_task t JOIN bty_work_order w
                ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo} AND t.task_no=#{taskNo} AND t.deleted=0
                AND w.store_no=#{storeNo} AND w.deleted=0 FOR UPDATE
                """)
        BtyServiceTask selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo);

        /** 锁定任务归属、可执行的工单与免费补做依据。无匹配返回 null，0 表示必须有足额绑定。 */
        @Select("""
                SELECT IF(t.scope_revision=${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPENING_SCOPE}
                         AND r.id IS NOT NULL,1,0)
                FROM bty_service_task t JOIN bty_work_order w
                  ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                LEFT JOIN bty_service_aftersale r ON r.tenant_no=w.tenant_no AND r.entity_no=w.entity_no
                  AND r.redo_appointment_no=w.appointment_no AND r.deleted=0
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                  AND t.task_no=#{taskNo} AND t.deleted=0 AND t.scope_revision<=w.scope_revision
                  AND w.store_no=#{storeNo} AND w.deleted=0 AND w.scope_frozen=0
                  AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL})
                LIMIT 1 FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        Integer lockExecutionScope(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                propagation = Propagation.MANDATORY)
        default int changeStatus(String entityNo, String storeNo, String taskNo, long expectedVersion,
                long expectedBindingRevision, String expectedStatus, String targetStatus, LocalDateTime occurredAt,
                String actorNo, LocalDateTime updatedAt) {
            Integer redo = lockExecutionScope(entityNo, storeNo, taskNo);
            return redo == null ? 0 : changeLockedStatus(entityNo, redo, taskNo, expectedVersion,
                    expectedBindingRevision, expectedStatus, targetStatus, occurredAt, actorNo, updatedAt);
        }

        @Update(
                """
                UPDATE bty_service_task SET status=#{targetStatus},
                started_at=CASE WHEN #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}' THEN COALESCE(started_at,#{occurredAt}) ELSE
                started_at END,
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0 AND
                version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status=#{expectedStatus} AND #{occurredAt} IS NOT NULL
                AND ((status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PENDING}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}' AND done_qty=0 AND started_at IS NULL)
                OR (status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PAUSED}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}' AND started_at IS NOT NULL AND
                #{occurredAt}>=started_at)
                OR (status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PAUSED}' AND #{occurredAt}>=started_at)
                OR (status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PENDING}' AND #{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}' AND done_qty=0
                AND voided_qty=qty AND started_at IS NULL))
                AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                AND (#{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}' OR (qty>voided_qty AND (
                #{redo}=1
                OR (#{expectedBindingRevision}>0
                AND (SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom=bty_service_task.uom)
                =bty_service_task.qty-bty_service_task.voided_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom<>bty_service_task.uom)))))
                """)
        int changeLockedStatus(
                @Param("entityNo") String entityNo,
                @Param("redo") int redo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("expectedStatus") String expectedStatus,
                @Param("targetStatus") String targetStatus,
                @Param("occurredAt") LocalDateTime occurredAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                propagation = Propagation.MANDATORY)
        default int recordCompletion(String entityNo, String storeNo, String taskNo, long expectedVersion,
                long expectedBindingRevision, BigDecimal incrementQty, LocalDateTime finishedAt, String actorNo,
                LocalDateTime updatedAt) {
            Integer redo = lockExecutionScope(entityNo, storeNo, taskNo);
            return redo == null ? 0 : recordLockedCompletion(entityNo, redo, taskNo, expectedVersion,
                    expectedBindingRevision, incrementQty, finishedAt, actorNo, updatedAt);
        }

        @Update(
                """
                UPDATE bty_service_task SET
                status=CASE WHEN done_qty+#{incrementQty}=qty-voided_qty THEN '${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}' ELSE status END,
                finished_at=CASE WHEN done_qty+#{incrementQty}=qty-voided_qty THEN #{finishedAt} ELSE finished_at
                END,
                done_qty=done_qty+#{incrementQty}, version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0 AND
                version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}' AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},6)
                AND done_qty+#{incrementQty}<=qty-voided_qty
                AND started_at IS NOT NULL AND #{finishedAt}>=started_at
                AND (
                #{redo}=1
                OR (#{expectedBindingRevision}>0
                AND (SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom=bty_service_task.uom)
                =bty_service_task.qty-bty_service_task.voided_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom<>bty_service_task.uom)))
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                AND (done_qty+#{incrementQty}<qty-voided_qty OR (EXISTS (SELECT 1 FROM bty_service_step present_step
                WHERE present_step.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND present_step.entity_no=#{entityNo}
                AND present_step.task_no=#{taskNo} AND present_step.deleted=0)
                AND NOT EXISTS (SELECT 1 FROM bty_service_step s
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.task_no=#{taskNo} AND s.deleted=0
                AND (s.status NOT IN (${@ai.neargo.shop.beauty.entity.BtyServiceStep@PASSED_SQL}) OR (s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@DONE}' AND s.finished_at IS NULL)
                OR s.finished_at>#{finishedAt}))))
                """)
        int recordLockedCompletion(
                @Param("entityNo") String entityNo,
                @Param("redo") int redo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("finishedAt") LocalDateTime finishedAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 提前结束：做了的记 {@code doneQty}，其余作废；一点没做的是 {@code VOIDED}，否则 {@code DONE}
         * （TDD-美业换人接手与提前结束 规则 12、13）。只认服务中或暂停、还没记过数量的任务。
         */
        @Update(
                """
                UPDATE bty_service_task SET
                status=CASE WHEN #{doneQty}=0 THEN '${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}' ELSE '${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}' END,
                done_qty=#{doneQty}, voided_qty=qty-#{doneQty}, finished_at=#{finishedAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{finishedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND version=#{expectedVersion} AND done_qty=0 AND voided_qty=0 AND #{doneQty}>=0 AND #{doneQty}<qty
                AND status IN ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@PAUSED}')
                AND started_at IS NOT NULL AND #{finishedAt}>=started_at
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND w.status='${@ai.neargo.shop.beauty.entity.BtyWorkOrder@IN_SERVICE}' AND w.scope_frozen=0)
                """)
        int stop(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("doneQty") BigDecimal doneQty,
                @Param("finishedAt") LocalDateTime finishedAt,
                @Param("actorNo") String actorNo);

        /** 换技师：改任务的执行快照（里面的安排就是当前由谁做）。只改还没了结的任务，状态不动。 */
        @Update(
                """
                UPDATE bty_service_task SET execution_snapshot=#{snapshot}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND version=#{expectedVersion}
                AND status IN (${@ai.neargo.shop.beauty.entity.BtyServiceTask@UNFINISHED_SQL})
                """)
        int changeAssignments(
                @Param("entityNo") String entityNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("snapshot") String snapshot,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 记下这次执行动作的键与参数摘要（同键重放按它核对），与动作同一事务。 */
        @Update(
                """
                UPDATE bty_service_task SET action_key_hash=#{keyHash}, action_hash=#{requestHash}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND version=#{expectedVersion}
                """)
        int stampAction(
                @Param("entityNo") String entityNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("keyHash") String keyHash,
                @Param("requestHash") String requestHash,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_service_task SET binding_revision=#{newBindingRevision}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0 AND
                version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status IN (${@ai.neargo.shop.beauty.entity.BtyServiceTask@UNFINISHED_SQL}) AND #{newBindingRevision}>binding_revision
                AND qty>voided_qty
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL}) AND w.scope_frozen=0) AND #{newBindingRevision}>0
                AND (SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{newBindingRevision} AND b.deleted=0 AND b.uom=bty_service_task.uom)
                =bty_service_task.qty-bty_service_task.voided_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{newBindingRevision} AND b.deleted=0 AND b.uom<>bty_service_task.uom) AND
                #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int switchBindingRevision(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("newBindingRevision") long newBindingRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 把未开工的任务推到一个没有绑定行的新版本（{@code binding_revision+1}），即视为未结、可再送审
         * （TDD-美业结账改走零售门店订单 规则 6、R6：零售门店订单取消后用）。旧版本的绑定行原样留作历史。
         * 版本或前态不符、工单已冻结、新版本上已有绑定行都返回 0。
         */
        @Update(
                """
                UPDATE bty_service_task SET binding_revision=binding_revision+1, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PENDING}' AND started_at IS NULL AND done_qty=0
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN ('${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPEN}','${@ai.neargo.shop.beauty.entity.BtyWorkOrder@IN_SERVICE}')
                AND w.scope_frozen=0)
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision}+1)
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int advanceToEmptyBinding(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 未开工的任务作废：作废数量记满、状态 {@code VOIDED}，绑定版本不动（TDD-美业结账改走零售门店订单 规则 7：零售门店订单
         * 全额退款后用）。版本、绑定版本或前态不符、已开工、工单已冻结或已结束都返回 0。
         */
        @Update(
                """
                UPDATE bty_service_task SET status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}', voided_qty=qty,
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PENDING}' AND started_at IS NULL AND done_qty=0
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN ('${@ai.neargo.shop.beauty.entity.BtyWorkOrder@OPEN}','${@ai.neargo.shop.beauty.entity.BtyWorkOrder@IN_SERVICE}')
                AND w.scope_frozen=0)
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int voidUnstarted(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }

    /** 任务步骤实例；调用者在本域短事务按根→任务→子行锁序操作。 */
    public interface ServiceStepMapper extends IndustryTableMapper<BtyServiceStep> {
        /** A task number alone cannot authorize rows from a foreign or deleted parent. */
        @Select(
                """
                SELECT c.* FROM bty_service_step c JOIN bty_service_task t
                  ON t.tenant_no=c.tenant_no AND t.entity_no=c.entity_no AND t.task_no=c.task_no
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no
                  AND w.work_order_no=t.work_order_no
                WHERE c.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND c.entity_no=#{entityNo} AND c.task_no=#{taskNo} AND c.deleted=0
                  AND t.work_order_no=#{workOrderNo} AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                  AND t.scope_revision>0 AND t.scope_revision<=w.scope_revision ORDER BY c.id
                """)
        List<BtyServiceStep> selectForTask(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("taskNo") String taskNo);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                propagation = Propagation.MANDATORY)
        default int completeStep(String entityNo, String storeNo, String stepNo, String taskNo, long expectedVersion,
                LocalDateTime finishedAt, String resultSnapshot, String actorNo, LocalDateTime updatedAt) {
            if (lockRunningTask(entityNo, storeNo, taskNo) == null) {
                return 0;
            }
            return completeLockedStep(entityNo, stepNo, taskNo, expectedVersion, finishedAt, resultSnapshot,
                    actorNo, updatedAt);
        }

        /** 步骤 CAS 自联检查前置步骤，父链在同一事务中保持锁定。 */
        @Select("""
                SELECT t.id FROM bty_service_task t JOIN bty_work_order w
                  ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                  AND t.task_no=#{taskNo} AND t.deleted=0 AND t.scope_revision<=w.scope_revision
                  AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}'
                  AND w.deleted=0 AND w.store_no=#{storeNo} AND w.scope_frozen=0
                  AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL}) FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        Long lockRunningTask(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo);

        @Update(
                """
                UPDATE bty_service_step s
                LEFT JOIN bty_service_step earlier_step ON earlier_step.tenant_no=s.tenant_no AND
                earlier_step.entity_no=s.entity_no
                AND earlier_step.task_no=s.task_no AND earlier_step.deleted=0 AND
                earlier_step.sequence_no<s.sequence_no
                AND earlier_step.status NOT IN (${@ai.neargo.shop.beauty.entity.BtyServiceStep@PASSED_SQL})
                SET s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@DONE}', s.finished_at=#{finishedAt}, s.result_snapshot=#{resultSnapshot},
                s.version=s.version+1, s.updated_by=#{actorNo}, s.updated_at=#{updatedAt}
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.step_no=#{stepNo} AND s.task_no=#{taskNo}
                AND s.deleted=0 AND s.version=#{expectedVersion} AND s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@IN_PROGRESS}'
                AND s.started_at IS NOT NULL AND #{finishedAt}>=s.started_at AND earlier_step.id IS NULL
                AND #{resultSnapshot} IS NOT NULL AND JSON_VALID(#{resultSnapshot}) AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int completeLockedStep(
                @Param("entityNo") String entityNo,
                @Param("stepNo") String stepNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("finishedAt") LocalDateTime finishedAt,
                @Param("resultSnapshot") String resultSnapshot,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 提前结束时，没做完的步骤记跳过；做完的不动。调用者已锁任务。 */
        @Update(
                """
                UPDATE bty_service_step SET status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@SKIPPED}', version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0
                AND status NOT IN (${@ai.neargo.shop.beauty.entity.BtyServiceStep@PASSED_SQL})
                """)
        int skipUnfinished(
                @Param("entityNo") String entityNo,
                @Param("taskNo") String taskNo,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 开始下一步：前面的步骤都已完成或跳过、没有进行中的步骤，任务在服务中。 */
        @Update(
                """
                UPDATE bty_service_step s
                JOIN bty_service_task t ON t.tenant_no=s.tenant_no AND t.entity_no=s.entity_no AND t.task_no=s.task_no
                LEFT JOIN bty_service_step blocking_step ON blocking_step.tenant_no=s.tenant_no
                AND blocking_step.entity_no=s.entity_no AND blocking_step.task_no=s.task_no AND blocking_step.deleted=0
                AND blocking_step.id<>s.id AND (blocking_step.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@IN_PROGRESS}'
                OR (blocking_step.sequence_no<s.sequence_no AND blocking_step.status NOT IN (${@ai.neargo.shop.beauty.entity.BtyServiceStep@PASSED_SQL})))
                SET s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@IN_PROGRESS}', s.started_at=#{startedAt}, s.version=s.version+1, s.updated_by=#{actorNo},
                s.updated_at=#{updatedAt}
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.step_no=#{stepNo} AND s.task_no=#{taskNo}
                AND s.deleted=0 AND s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@PENDING}' AND blocking_step.id IS NULL
                AND t.deleted=0 AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@IN_SERVICE}'
                """)
        int startStep(
                @Param("entityNo") String entityNo,
                @Param("stepNo") String stepNo,
                @Param("taskNo") String taskNo,
                @Param("startedAt") LocalDateTime startedAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }

    public interface ServiceAftersaleMapper extends IndustryTableMapper<BtyServiceAftersale> {
        /** 从 {@code from} 推进到行上现在的进度，进度相关的列一起写；版本或原进度对不上返回 0。 */
        @Update(
                """
                UPDATE bty_service_aftersale SET status=#{row.status}, refund_amount=#{row.refundAmount},
                refunded_amount=#{row.refundedAmount}, refund_basis=#{row.refundBasis},
                refund_attempt=#{row.refundAttempt}, refund_no=#{row.refundNo}, failure_code=#{row.failureCode},
                close_reason=#{row.closeReason},
                checked_at=#{row.checkedAt}, redone_at=#{row.redoneAt}, redone_by=#{row.redoneBy},
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo}
                AND aftersale_no=#{row.aftersaleNo} AND deleted=0 AND version=#{row.version} AND status=#{from}
                """)
        int advance(@Param("row") BtyServiceAftersale row, @Param("from") String from,
                @Param("actorNo") String actorNo, @Param("updatedAt") LocalDateTime updatedAt);

        /** 待补做的记下它排的预约；版本对不上（刚被别人排过、点了已补做）返回 0。 */
        @Update(
                """
                UPDATE bty_service_aftersale SET redo_appointment_no=#{appointmentNo},
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND aftersale_no=#{aftersaleNo} AND deleted=0 AND version=#{expectedVersion}
                AND status='${@ai.neargo.shop.beauty.entity.BtyServiceAftersale@REDO_PENDING}'
                """)
        int scheduleRedo(@Param("entityNo") String entityNo, @Param("aftersaleNo") String aftersaleNo,
                @Param("expectedVersion") long expectedVersion, @Param("appointmentNo") String appointmentNo,
                @Param("actorNo") String actorNo, @Param("updatedAt") LocalDateTime updatedAt);
    }

    /** 实际服务人员参与段；调用者在本域短事务按根→任务→子行锁序操作。 */
    /** 服务参与在行业共用的指派表 {@code ind_assignment}，只碰对象类型 {@code TASK} 的行（B-4）。 */
    public interface ServiceParticipationMapper extends IndustryTableMapper<BtyServiceParticipation> {
        /** A task number alone cannot authorize rows from a foreign or deleted parent. */
        @Select(
                """
                SELECT ${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@COLUMNS}
                FROM ind_assignment p JOIN bty_service_task t
                  ON t.tenant_no=p.tenant_no AND t.entity_no=p.entity_no AND t.task_no=p.target_no
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no
                  AND w.work_order_no=t.work_order_no
                WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND p.entity_no=#{entityNo} AND p.target_type='TASK'
                  AND p.target_no=#{taskNo} AND p.deleted=0
                  AND t.work_order_no=#{workOrderNo} AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                  AND t.scope_revision>0 AND t.scope_revision<=w.scope_revision ORDER BY p.id
                """)
        List<BtyServiceParticipation> selectForTask(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("taskNo") String taskNo);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE ind_assignment p
                JOIN bty_service_task t ON t.tenant_no=p.tenant_no AND t.entity_no=p.entity_no AND
                p.target_type='TASK' AND t.task_no=p.target_no
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND
                w.work_order_no=t.work_order_no
                SET p.ended_at=#{endedAt}, p.handover_reason=#{reason}, p.status='${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@ENDED}', p.version=p.version+1,
                p.updated_by=#{actorNo}, p.updated_at=#{updatedAt}
                WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND p.entity_no=#{entityNo} AND p.assignment_no=#{participationNo}
                AND p.deleted=0 AND p.version=#{expectedVersion} AND p.ended_at IS NULL AND #{endedAt}>=p.started_at
                AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL},'${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int endParticipation(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("participationNo") String participationNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("endedAt") LocalDateTime endedAt,
                @Param("reason") String reason,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 报表：窗口内做完的项目，各人实际做了几项、其中几项是顾客指定、一共做了多少秒（TDD-美业业绩归属与售后不再处理）。
         * 一项里换过人的，每个人都算；同一人几段算一项。做完的任务没有还开着的参与段。
         */
        @Select(
                """
                SELECT p.personnel_no AS personnel_no, COUNT(DISTINCT p.target_no) AS n,
                  COUNT(DISTINCT CASE WHEN p.designated=1 THEN p.target_no END) AS designated,
                  SUM(TIMESTAMPDIFF(SECOND, p.started_at, p.ended_at)) AS seconds
                FROM bty_service_task t
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no
                  AND w.work_order_no=t.work_order_no AND w.store_no=#{storeNo} AND w.deleted=0
                JOIN ind_assignment p ON p.tenant_no=t.tenant_no AND p.entity_no=t.entity_no AND p.target_no=t.task_no
                  AND p.target_type='${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@TARGET_TYPE}'
                  AND p.assignment_kind='${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@KIND}' AND p.deleted=0
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo} AND t.deleted=0
                  AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}'
                  AND t.finished_at>=#{from} AND t.finished_at<#{to}
                GROUP BY p.personnel_no ORDER BY n DESC, p.personnel_no LIMIT 200
                """)
        java.util.List<java.util.Map<String, Object>> reportPersonnelWork(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to);

        /** 从 {@code from} 起在本店做过服务的人员号。 */
        @Select(
                """
                SELECT DISTINCT personnel_no FROM ind_assignment
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                AND target_type='${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@TARGET_TYPE}'
                AND deleted=0 AND started_at>=#{from} AND personnel_no IS NOT NULL
                """)
        List<String> selectPersonnel(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from);

        /** 已经结束的参与段补记原因（暂停中换人或提前结束时，那一段在暂停时就结束了）。 */
        @Update(
                """
                UPDATE ind_assignment SET handover_reason=#{reason}, version=version+1, updated_by=#{actorNo},
                updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND assignment_no=#{participationNo}
                AND target_type='${@ai.neargo.shop.beauty.entity.BtyServiceParticipation@TARGET_TYPE}'
                AND deleted=0 AND version=#{expectedVersion} AND ended_at IS NOT NULL
                """)
        int recordReason(
                @Param("entityNo") String entityNo,
                @Param("participationNo") String participationNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("reason") String reason,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }


    /** 提交与恢复意图；外部权威结果由业务Service验证，不持锁调用外部。 */
    public interface ServiceSubmissionMapper extends IndustryTableMapper<BtyServiceSubmission> {
        /**
         * Keyset traversal stays inside one read-only RR manifest up to its captured maximum. 账单只收零售门店订单送审
         * （{@code Action.TRADE}，TDD-美业结账改走零售门店订单 S6）。
         */
        @Select(
                """
                SELECT COALESCE(MAX(s.id),0) FROM bty_service_submission s JOIN bty_work_order w
                  ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no AND w.store_no=s.store_no
                  AND w.work_order_no=s.work_order_no AND w.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND s.work_order_no=#{workOrderNo} AND s.deleted=0
                  AND s.action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                """)
        long sourceMaximum(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        @Select(
                """
                <script>
                SELECT s.* FROM bty_service_submission s JOIN bty_work_order w
                  ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no AND w.store_no=s.store_no
                  AND w.work_order_no=s.work_order_no AND w.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND s.work_order_no=#{workOrderNo} AND s.deleted=0
                  AND s.action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                  AND s.id &gt; #{afterId} AND s.id &lt;= #{maxId}
                ORDER BY s.id LIMIT 100
                </script>
                """)
        List<BtyServiceSubmission> selectWorkOrderPage(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("afterId") long afterId,
                @Param("maxId") long maxId);

        /** 工单上仍有效或已全额退款的零售门店订单送审：随单买的商品付没付由它们推出（TDD-美业随单买商品）。 */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND work_order_no=#{workOrderNo} AND deleted=0
                  AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                  AND trade_state IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@ACTIVE_SQL},
                    '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@REFUNDED}')
                ORDER BY id
                """)
        List<BtyServiceSubmission> selectBilledForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /**
         * The root lock serializes pending selection overlap checks before any owner write. 交易进度仍占着任务的
         * （{@code TradeState.ACTIVE}）零售门店订单送审（R7）。
         */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND work_order_no=#{workOrderNo} AND deleted=0
                  AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                  AND trade_state IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@ACTIVE_SQL})
                ORDER BY id
                """)
        List<BtyServiceSubmission> selectActiveForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        @Select(
                """
                SELECT s.* FROM bty_service_submission s JOIN bty_work_order w
                  ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no AND w.store_no=s.store_no
                  AND w.work_order_no=s.work_order_no AND w.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND s.submission_no=#{submissionNo} AND s.deleted=0
                """)
        BtyServiceSubmission selectSubmission(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo);

        /** Only a real OPEN draft belonging to this authorized live root is projected. */
        @Select(
                """
                SELECT s.* FROM bty_service_submission s JOIN bty_work_order w
                  ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no AND w.store_no=s.store_no
                  AND w.work_order_no=s.work_order_no
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND s.work_order_no=#{workOrderNo} AND s.action='OPEN' AND s.deleted=0 AND w.deleted=0
                """)
        BtyServiceSubmission selectOpenForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /** 只读取已授权本地事实；不存在的行不提供创建互斥。 */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND request_key_hash=#{requestKeyHash} AND deleted=0
                AND (work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo} AND w.deleted=0
                AND w.work_order_no=bty_service_submission.work_order_no))
                """)
        BtyServiceSubmission selectByRequestKey(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("requestKeyHash") String requestKeyHash);

        /** 与 {@link #selectScopedForUpdate} 同条件、不加锁。 */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND submission_no=#{submissionNo} AND deleted=0
                AND (work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo} AND w.deleted=0
                AND w.work_order_no=bty_service_submission.work_order_no))
                """)
        BtyServiceSubmission selectScoped(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo);

        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND submission_no=#{submissionNo} AND deleted=0
                AND (work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo} AND w.deleted=0
                AND w.work_order_no=bty_service_submission.work_order_no))
                FOR UPDATE
                """)
        BtyServiceSubmission selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo);

        // ---- 零售门店订单送审（TDD-美业结账改走零售门店订单 R7、R8）：交易进度只看 trade_state ----

        /** 零售门店订单送审行（{@code Action.TRADE}）按门店订单号；订单号在主体内只对应一行。 */
        String BY_STORE_ORDER = """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_order_no=#{storeOrderNo} AND deleted=0
                AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                """;

        /** 事件消费、开工刷新按门店订单号找送审行；找不到（旧单或别的业态）返回 null。 */
        @Select(BY_STORE_ORDER)
        BtyServiceSubmission selectByStoreOrder(
                @Param("entityNo") String entityNo,
                @Param("storeOrderNo") String storeOrderNo);

        @Select(BY_STORE_ORDER + " FOR UPDATE")
        BtyServiceSubmission selectByStoreOrderForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeOrderNo") String storeOrderNo);

        /**
         * 恢复任务挑到期的零售门店订单送审行（规则 8，全部主体）：建单中、结果不明、取消中的观察时刻早于
         * {@code placingBefore}，待付的早于{@code awaitingBefore}；最早观察的先来。观察时刻一律 UTC。
         */
        @Select(
                """
                <script>
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND deleted=0
                AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND ((trade_state IN ('${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}',
                    '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@UNKNOWN}',
                    '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@CANCELLING}')
                  AND trade_observed_at &lt;= #{placingBefore})
                OR (trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@AWAITING_PAYMENT}'
                  AND trade_observed_at &lt;= #{awaitingBefore}))
                ORDER BY trade_observed_at, id
                LIMIT <choose><when test="limit &gt; 0 and limit &lt;= 100">#{limit}</when><otherwise>0</otherwise></choose>
                </script>
                """)
        List<BtyServiceSubmission> selectTradeDue(
                @Param("placingBefore") LocalDateTime placingBefore,
                @Param("awaitingBefore") LocalDateTime awaitingBefore,
                @Param("limit") int limit);

        /**
         * 恢复任务复查已付的送审行：工单还在做、观察时刻早于 {@code observedBefore}，并且——预约线上付的还没绑到工单上；
         * 或者工单在 {@code openedSince} 之后开的、绑着还没开工的任务（可能已被退掉）。预约线上付、还没到店的，观察时刻早于
         * {@code upcomingBefore}（可能已整单退掉）。最早观察的先来，时刻一律 UTC。
         */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<BtyServiceSubmission> selectPaidRecheckDue(LocalDateTime observedBefore,
                LocalDateTime openedSince, LocalDateTime upcomingBefore, int limit) {
            if (limit < 1 || limit > 100) {
                return List.of();
            }
            return dueRows(paidPrepayments(observedBefore, upcomingBefore, limit),
                    null, null, observedBefore, openedSince, null, true, limit);
        }

        /** 退款后未收尾的预约，或任务已作废但仍占时段、或工单尚待收尾的送审行。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<BtyServiceSubmission> selectRefundUnsettled(String entityNo, String storeNo,
                LocalDateTime observedBefore, LocalDateTime now, int limit) {
            if (limit < 1 || limit > 100) {
                return List.of();
            }
            return dueRows(refundedPrepayments(entityNo, storeNo, observedBefore, limit),
                    entityNo, storeNo, observedBefore, null, now, false, limit);
        }

        /** 单批只传主键和排序键。每个分支先去重再取前 N，全局归并仍保留最早 N 个不同送审行。 */
        record Due(long id, LocalDateTime observedAt) {}

        /** 已付查待开工项，退款查作废项。后者还需核对工单是否尚待收尾，或该项是否仍占时段。 */
        record Candidate(long id, String appointmentNo, boolean due) {}

        private List<BtyServiceSubmission> dueRows(List<Due> prepayments, String entity, String store,
                LocalDateTime before, LocalDateTime openedSince, LocalDateTime now, boolean paid, int limit) {
            var due = new TreeSet<>(Comparator
                    .comparing(Due::observedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparingLong(Due::id));
            due.addAll(prepayments);
            long cursor = 0;
            int batchSize = 256;
            while (true) {
                var batch = candidateTasks(entity, store, openedSince, paid, cursor, batchSize);
                var ids = new ArrayList<Long>(batch.size());
                var checkHolds = new ArrayList<Candidate>();
                for (var task : batch) {
                    if (task.due()) {
                        ids.add(task.id());
                    } else if (task.appointmentNo() != null) {
                        checkHolds.add(task);
                    }
                }
                if (!checkHolds.isEmpty()) {
                    ids.addAll(stillHeld(checkHolds, now));
                }
                if (!ids.isEmpty()) {
                    due.addAll(boundDue(ids, before, paid, limit));
                    while (due.size() > limit) {
                        due.pollLast();
                    }
                }
                if (batch.size() < batchSize) {
                    break;
                }
                cursor = batch.getLast().id();
            }
            return due.isEmpty() ? List.of() : dueDetails(due);
        }

        @Select("""
                SELECT p.id, p.trade_observed_at AS observed_at FROM bty_service_submission p
                WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND p.deleted=0
                  AND p.work_order_no IS NULL AND p.trade_observed_at<=#{before}
                  AND p.action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@APPOINTMENT_PREPAY}'
                  AND p.trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}'
                  AND (EXISTS (SELECT 1 FROM bty_work_order w
                    WHERE w.tenant_no=p.tenant_no AND w.entity_no=p.entity_no AND w.store_no=p.store_no
                      AND w.appointment_no=p.appointment_no AND w.deleted=0 AND w.scope_frozen=0
                      AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL}))
                    OR (p.trade_observed_at<=#{upcomingBefore} AND EXISTS (SELECT 1 FROM bty_appointment a
                      WHERE a.tenant_no=p.tenant_no AND a.entity_no=p.entity_no
                        AND a.appointment_no=p.appointment_no AND a.deleted=0
                        AND a.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}')))
                ORDER BY p.trade_observed_at,p.id LIMIT #{limit}
                """)
        List<Due> paidPrepayments(@Param("before") LocalDateTime before,
                @Param("upcomingBefore") LocalDateTime upcomingBefore, @Param("limit") int limit);

        @Select("""
                <script>
                SELECT p.id, p.trade_observed_at AS observed_at FROM bty_service_submission p
                JOIN bty_appointment a ON a.tenant_no=p.tenant_no AND a.entity_no=p.entity_no
                  AND a.appointment_no=p.appointment_no AND a.deleted=0
                  AND a.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}'
                WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND p.deleted=0
                  AND p.work_order_no IS NULL
                  <if test="entity != null">AND p.entity_no=#{entity} AND p.store_no=#{store}</if>
                  <if test="before != null">AND p.trade_observed_at &lt;= #{before}</if>
                  AND p.action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@APPOINTMENT_PREPAY}'
                  AND p.trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@REFUNDED}'
                  AND NOT EXISTS (SELECT 1 FROM bty_service_submission n WHERE n.tenant_no=p.tenant_no
                    AND n.entity_no=p.entity_no AND n.appointment_no=p.appointment_no AND n.deleted=0
                    AND n.trade_state IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@ACTIVE_SQL}))
                ORDER BY p.trade_observed_at,p.id LIMIT #{limit}
                </script>
                """)
        List<Due> refundedPrepayments(@Param("entity") String entity, @Param("store") String store,
                @Param("before") LocalDateTime before, @Param("limit") int limit);

        @Select("""
                <script>
                SELECT t.id, w.appointment_no,
                <choose><when test="paid">1</when><otherwise>
                  (w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL})
                    AND NOT EXISTS (SELECT 1 FROM bty_service_task o WHERE o.tenant_no=w.tenant_no
                      AND o.entity_no=w.entity_no AND o.work_order_no=w.work_order_no AND o.deleted=0
                      AND o.status NOT IN ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@DONE}',
                        '${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}')))
                </otherwise></choose> AS due
                FROM bty_service_task t JOIN bty_work_order w
                  ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.deleted=0 AND w.deleted=0
                  AND t.id>#{cursor}
                  <if test="entity != null">AND t.entity_no=#{entity} AND w.store_no=#{store}</if>
                  <choose><when test="paid">
                    AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@PENDING}'
                    AND w.scope_frozen=0 AND w.created_at>=#{openedSince}
                    AND w.status IN (${@ai.neargo.shop.beauty.entity.BtyWorkOrder@WORKING_SQL})
                  </when><otherwise>
                    AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}'
                  </otherwise></choose>
                ORDER BY t.id LIMIT #{limit}
                </script>
                """)
        List<Candidate> candidateTasks(@Param("entity") String entity, @Param("store") String store,
                @Param("openedSince") LocalDateTime openedSince, @Param("paid") boolean paid,
                @Param("cursor") long cursor, @Param("limit") int limit);

        @Select("""
                <script>
                SELECT DISTINCT t.id FROM bty_service_task t
                JOIN bty_appointment a ON a.tenant_no=t.tenant_no AND a.entity_no=t.entity_no AND a.deleted=0
                JOIN rsv_booking_unit u ON u.tenant_no=a.tenant_no AND u.entity_no=a.entity_no
                  AND u.hold_no=a.hold_no AND u.deleted=0 AND u.released_at IS NULL AND u.consumed_at IS NULL
                  AND u.end_at>#{now} AND u.source_line_ref LIKE CONCAT(t.appointment_item_no, ':%')
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND (t.id,a.appointment_no) IN
                <foreach collection="tasks" item="t" open="(" separator="," close=")">
                  (#{t.id},#{t.appointmentNo})
                </foreach>
                </script>
                """)
        List<Long> stillHeld(@Param("tasks") List<Candidate> tasks, @Param("now") LocalDateTime now);

        /** 从这批任务主键出发走任务版本索引。绑定表没有送审号索引，从送审行反查会反复扫描绑定。 */
        @Select("""
                <script>
                SELECT /*+ JOIN_FIXED_ORDER() JOIN_INDEX(b uk_bty_trade_binding_2) */
                       DISTINCT s.id, s.trade_observed_at AS observed_at
                FROM bty_service_task t
                JOIN bty_trade_binding b ON b.tenant_no=t.tenant_no AND b.entity_no=t.entity_no
                  AND b.task_no=t.task_no AND b.binding_revision=t.binding_revision AND b.deleted=0
                JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
                  AND s.submission_no=b.submission_no AND s.deleted=0
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.id IN
                  <foreach collection="tasks" item="id" open="(" separator="," close=")">#{id}</foreach>
                <choose><when test="paid">
                  AND s.work_order_no=t.work_order_no AND s.trade_observed_at &lt;= #{before}
                  AND s.action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                  AND s.trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}'
                </when><otherwise>
                  <if test="before != null">AND s.trade_observed_at &lt;= #{before}</if>
                  AND s.trade_state IN ('${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}',
                    '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@REFUNDED}')
                </otherwise></choose>
                ORDER BY s.trade_observed_at,s.id LIMIT #{limit}
                </script>
                """)
        List<Due> boundDue(@Param("tasks") List<Long> tasks, @Param("before") LocalDateTime before,
                @Param("paid") boolean paid, @Param("limit") int limit);

        @Select("""
                <script>
                SELECT * FROM bty_service_submission
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND deleted=0 AND id IN
                  <foreach collection="rows" item="row" open="(" separator="," close=")">#{row.id}</foreach>
                ORDER BY trade_observed_at,id
                </script>
                """)
        List<BtyServiceSubmission> dueDetails(@Param("rows") Collection<Due> rows);

        /** 还占着的时段（UTC）。 */
        record HeldSlot(String appointmentNo, LocalDateTime startAt, LocalDateTime endAt) {}

        record SlotSource(long id, String appointmentNo, String holdNo) {}

        record SlotTimes(long id, LocalDateTime startAt, LocalDateTime endAt) {}

        /** 列表一次取全，缺预约无结果，已放掉的预约保留预约号和空时间。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default Map<Long, HeldSlot> selectHeldSlots(String entity, List<Long> ids, LocalDateTime now) {
            if (ids.isEmpty()) {
                return Map.of();
            }
            var sources = slotSources(entity, ids);
            if (sources.isEmpty()) {
                return Map.of();
            }
            var times = slotTimes(entity, sources, now);
            var result = new HashMap<Long, HeldSlot>();
            for (var source : sources) {
                var slot = times.get(source.id());
                result.put(source.id(), new HeldSlot(source.appointmentNo(), slot == null ? null : slot.startAt(),
                        slot == null ? null : slot.endAt()));
            }
            return result;
        }

        @Select("""
                <script>
                SELECT s.id, a.appointment_no, a.hold_no FROM bty_service_submission s
                LEFT JOIN bty_work_order w ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
                  AND w.work_order_no=s.work_order_no AND w.deleted=0
                JOIN bty_appointment a ON a.tenant_no=s.tenant_no AND a.entity_no=s.entity_no
                  AND a.appointment_no=COALESCE(w.appointment_no,s.appointment_no) AND a.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entity}
                  AND s.deleted=0 AND s.id IN
                  <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </script>
                """)
        List<SlotSource> slotSources(@Param("entity") String entity, @Param("ids") List<Long> ids);

        /** 到店前看整张预约，到店后只看同工单作废项。按送审行与占用号配对，避免合入别的预约。 */
        @Select("""
                <script>
                SELECT s.id, MIN(u.start_at) AS start_at, MAX(u.end_at) AS end_at
                FROM bty_service_submission s JOIN rsv_booking_unit u
                  ON u.tenant_no=s.tenant_no AND u.entity_no=s.entity_no
                  AND u.deleted=0 AND u.released_at IS NULL AND u.consumed_at IS NULL AND u.end_at>#{now}
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entity}
                  AND (s.id,u.hold_no) IN
                  <foreach collection="sources" item="source" open="(" separator="," close=")">
                    (#{source.id},#{source.holdNo})
                  </foreach>
                  AND (s.work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_service_task t
                    WHERE t.tenant_no=s.tenant_no AND t.entity_no=s.entity_no AND t.work_order_no=s.work_order_no
                    AND t.deleted=0 AND t.status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@VOIDED}'
                    AND u.source_line_ref LIKE CONCAT(t.appointment_item_no, ':%')))
                GROUP BY s.id
                </script>
                """)
        @MapKey("id")
        Map<Long, SlotTimes> slotTimes(@Param("entity") String entity, @Param("sources") List<SlotSource> sources,
                @Param("now") LocalDateTime now);

        /**
         * 收了款没用上的送审行（TDD-美业收退款异常待办 规则 1）：已付，那张门店订单一项服务都没绑上过，并且是柜台送审的、
         * 已挂到工单上的，或预约已取消的。还没到店、刚开单等着补绑的不算；付过又爽约的也不算（店里可能按规则不退）；只有商品的单
         * 本来就不绑服务，也不算。新的在前。
         *
         * @param entityNo       为空表示各店一起查
         * @param observedBefore 为空表示不看最近一次核对的时刻（UTC）
         */
        @Select(
                """
                <script>
                SELECT s.* FROM bty_service_submission s
                LEFT JOIN bty_appointment a ON a.tenant_no=s.tenant_no AND a.entity_no=s.entity_no
                  AND a.appointment_no=s.appointment_no AND a.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.deleted=0
                  <if test="entityNo != null">AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}</if>
                  <if test="observedBefore != null">AND s.trade_observed_at &lt;= #{observedBefore}</if>
                  AND s.action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                  AND s.trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}'
                  AND (s.work_order_no IS NOT NULL
                    OR a.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@CANCELLED}')
                  AND JSON_LENGTH(s.frozen_command,'$.tasks')>0
                  AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no=s.tenant_no
                    AND b.entity_no=s.entity_no
                    AND b.source_kind='${@ai.neargo.shop.beauty.entity.BtyTradeBinding@SOURCE_STORE_ORDER}'
                    AND b.source_no=s.store_order_no AND b.deleted=0)
                ORDER BY s.id DESC LIMIT #{limit}
                </script>
                """)
        List<BtyServiceSubmission> selectPaidUnused(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("observedBefore") LocalDateTime observedBefore,
                @Param("limit") int limit);

        /** 预约线上付送审行里仍有效的那一行（交易进度在 {@code TradeState.ACTIVE}）；一个预约最多一行。 */
        String ACTIVE_PREPAY = """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND appointment_no=#{appointmentNo} AND deleted=0
                AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@APPOINTMENT_PREPAY}'
                AND trade_state IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@ACTIVE_SQL})
                ORDER BY id
                """;

        @Select(ACTIVE_PREPAY)
        List<BtyServiceSubmission> selectActivePrepay(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /** 同上并加锁；建预约送审行前先锁预约单，再用它判「已有未取消的」。 */
        @Select(ACTIVE_PREPAY + " FOR UPDATE")
        List<BtyServiceSubmission> selectActivePrepayForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /** 预约的全部线上付送审行（任何交易进度），最早的在前：最后一行是「当前」付款状态；行数 + 1 是下一代的代次（R7）。 */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND appointment_no=#{appointmentNo} AND deleted=0
                AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@APPOINTMENT_PREPAY}'
                ORDER BY id
                """)
        List<BtyServiceSubmission> selectPrepayHistory(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /**
         * 到店开单后把预约线上付送审行挂到工单上（规则 11）：只补一次（{@code work_order_no} 为空才写），已挂同一工单的
         * 返回 0 由调用者核对。
         */
        @Update(
                """
                UPDATE bty_service_submission SET work_order_no=#{workOrderNo}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                AND submission_no=#{submissionNo} AND deleted=0 AND work_order_no IS NULL
                AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@APPOINTMENT_PREPAY}'
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int attachWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * 交易进度只前进（{@code TradeState.canAdvance}）：不是允许的前进直接返回 0（重复或过期的事件即幂等）。
         * 门店订单号一经写上不再改；{@code paidMinor} 为空时保留原值；{@code REJECTED} 必须带 {@code failureCode}。
         */
        default int advanceTrade(String entityNo, String submissionNo, String expectedState, String targetState,
                String storeOrderNo, Long paidMinor, String failureCode, LocalDateTime observedAt, String actorNo) {
            if (!BtyServiceSubmission.TradeState.canAdvance(expectedState, targetState)) return 0;
            return casTradeState(entityNo, submissionNo, expectedState, targetState, storeOrderNo, paidMinor,
                    failureCode, observedAt, actorNo);
        }

        /** 只供 {@link #advanceTrade}：前进规则在 Java 一处，这里只做比较并交换。 */
        @Update(
                """
                UPDATE bty_service_submission SET trade_state=#{targetState},
                store_order_no=COALESCE(store_order_no,#{storeOrderNo}),
                trade_paid_amount=COALESCE(#{paidMinor},trade_paid_amount),
                trade_observed_at=#{observedAt}, failure_code=#{failureCode},
                version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND trade_state=#{expectedState}
                AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND (#{storeOrderNo} IS NULL OR store_order_no IS NULL OR store_order_no=#{storeOrderNo})
                AND (#{targetState}<>'${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@REJECTED}'
                  OR (#{failureCode} IS NOT NULL AND LENGTH(TRIM(#{failureCode}))>0))
                AND (#{paidMinor} IS NULL OR #{paidMinor}>=0)
                AND #{observedAt} IS NOT NULL AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0
                """)
        int casTradeState(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedState") String expectedState,
                @Param("targetState") String targetState,
                @Param("storeOrderNo") String storeOrderNo,
                @Param("paidMinor") Long paidMinor,
                @Param("failureCode") String failureCode,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        /** 进度不变时只记观察值（已收金额、观察时刻），如部分付款或恢复任务的一次查询；进度变了返回 0。 */
        @Update(
                """
                UPDATE bty_service_submission SET trade_paid_amount=COALESCE(#{paidMinor},trade_paid_amount),
                trade_observed_at=#{observedAt}, version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND trade_state=#{expectedState}
                AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND (#{paidMinor} IS NULL OR #{paidMinor}>=0)
                AND #{observedAt} IS NOT NULL AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0
                """)
        int observeTrade(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedState") String expectedState,
                @Param("paidMinor") Long paidMinor,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        /**
         * 认领一次向零售建单，记成建单中：刚写下的（版本 0）、上次已经回来但结果不明的，或上次认领早于 {@code staleBefore} 的。
         * 返回 0 表示别人正在建，或已经有结果（TDD-美业卡住的结账收场 §2 规则 1）。
         */
        @Update(
                """
                UPDATE bty_service_submission SET trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}',
                trade_observed_at=#{observedAt}, version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND version=#{expectedVersion}
                AND (trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@UNKNOWN}'
                  OR (trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}'
                    AND (version=0 OR trade_observed_at <= #{staleBefore})))
                """)
        int beginPlacing(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("staleBefore") LocalDateTime staleBefore,
                @Param("actorNo") String actorNo);

        /** 认领着的这一次记下「按原内容建不成」：之后只收场，不再送原内容，也不绑回来的单。 */
        @Update(
                """
                UPDATE bty_service_submission SET failure_code=#{failureCode},
                trade_observed_at=#{observedAt}, version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND version=#{expectedVersion}
                AND trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}'
                """)
        int markUnplaceable(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("failureCode") String failureCode,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        // ---- 按试算建单与记履约（TDD-美业接零售试算与记履约 §4） ----

        /**
         * 认领一次建单：刚写下、没人认领过的（版本 0），或上次认领早于 {@code staleBefore} 的。返回 0 表示别人正在建。
         */
        @Update(
                """
                UPDATE bty_service_submission SET trade_observed_at=#{observedAt},
                version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                AND trade_state IN ('${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}',
                  '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@UNKNOWN}')
                AND version=#{expectedVersion} AND (version=0 OR trade_observed_at <= #{staleBefore})
                """)
        int claimPlacing(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("staleBefore") LocalDateTime staleBefore,
                @Param("actorNo") String actorNo);

        /**
         * 建单前先记下试算单。{@code previous} 是现在记着的那张（第一次为空）：只有第一次建单就因为它过期被零售拒绝时才换，
         * 那时肯定没有单在路上。
         */
        @Update(
                """
                UPDATE bty_service_submission SET quote_no=#{quoteNo}, quote_digest=#{digest},
                quote_expires_at=#{expiresAt}, trade_observed_at=#{observedAt},
                version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                AND trade_state IN ('${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PLACING}',
                  '${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@UNKNOWN}')
                AND quote_no <=> #{previous}
                """)
        int attachQuote(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("previous") String previous,
                @Param("quoteNo") String quoteNo,
                @Param("digest") String digest,
                @Param("expiresAt") LocalDateTime expiresAt,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        /** 记下零售支付组号；同一号重复写无害，换号返回 0。 */
        @Update(
                """
                UPDATE bty_service_submission SET pay_group_no=#{payGroupNo},
                version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                AND (pay_group_no IS NULL OR pay_group_no=#{payGroupNo})
                """)
        int attachPayGroup(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("payGroupNo") String payGroupNo,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        /**
         * 记一次履约的结果。{@code fulfilledQty} 为空 = 没记成，只推后下一次。版本对不上（期间有退款等）返回 0，
         * 由恢复任务按最新的数再算。
         */
        @Update(
                """
                UPDATE bty_service_submission SET fulfilled_qty=COALESCE(#{fulfilledQty},fulfilled_qty),
                fulfilled_version=COALESCE(#{fulfilledVersion},fulfilled_version),
                fulfilled_at=#{fulfilledAt}, trade_observed_at=#{observedAt},
                version=version+1, updated_by=#{actorNo}, updated_at=#{observedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND submission_no=#{submissionNo}
                AND deleted=0 AND action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                AND trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}'
                AND version=#{expectedVersion} AND pay_group_no IS NOT NULL AND fulfilled_at IS NULL
                """)
        int recordFulfillment(
                @Param("entityNo") String entityNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("fulfilledQty") BigDecimal fulfilledQty,
                @Param("fulfilledVersion") Long fulfilledVersion,
                @Param("fulfilledAt") LocalDateTime fulfilledAt,
                @Param("observedAt") LocalDateTime observedAt,
                @Param("actorNo") String actorNo);

        /**
         * 要补记履约的送审行（全部主体）：已付、按试算建的单，已了结的份数（做过一部分的按整份）多于已记的；或者已记过、零售订单还没完成的，
         * 隔得更久看一次——部分退款的通知可能丢了。最早观察的先来。
         */
        @Select(
                """
                SELECT s.* FROM bty_service_submission s
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.deleted=0
                AND s.action='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@STORE_SALE}'
                AND s.trade_state='${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@PAID}'
                AND s.pay_group_no IS NOT NULL AND s.fulfilled_at IS NULL
                AND s.trade_observed_at <= #{observedBefore}
                AND ((s.fulfilled_qty > 0 AND s.trade_observed_at <= #{recheckBefore})
                  OR COALESCE(s.fulfilled_qty,0) < (SELECT COALESCE(SUM(CASE WHEN t.done_qty>0 THEN t.qty ELSE 0 END),0)
                  FROM bty_trade_binding b JOIN bty_service_task t ON t.tenant_no=b.tenant_no AND t.entity_no=b.entity_no
                    AND t.task_no=b.task_no AND t.binding_revision=b.binding_revision AND t.deleted=0
                  WHERE b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no AND b.submission_no=s.submission_no
                    AND b.deleted=0))
                ORDER BY s.trade_observed_at, s.id LIMIT #{limit}
                """)
        List<BtyServiceSubmission> selectFulfillmentDue(
                @Param("observedBefore") LocalDateTime observedBefore,
                @Param("recheckBefore") LocalDateTime recheckBefore,
                @Param("limit") int limit);
    }

    /** 不可变来源绑定历史；从双父链确认范围，按版本批读。 */
    public interface TradeBindingMapper extends IndustryTableMapper<BtyTradeBinding> {
        /** 当前绑定必须同时匹配本店有效工单、任务当前版本、同一工单的有效送审行。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<BtyTradeBinding> selectCurrentForWorkOrder(String entityNo, String storeNo, String workOrderNo) {
            var tasks = scopedTasks(entityNo, storeNo, workOrderNo, null);
            return tasks.isEmpty() ? List.of() : taskBindings(entityNo, storeNo, tasks, null);
        }

        /** 按指定历史版本读取时，尚未挂到工单上的送审行也可用。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<BtyTradeBinding> selectByTaskRevisions(String entityNo, String storeNo, List<String> taskNos,
                long bindingRevision) {
            if (taskNos == null || taskNos.isEmpty()) {
                return List.of();
            }
            var tasks = scopedTasks(entityNo, storeNo, null, taskNos);
            return tasks.isEmpty() ? List.of() : taskBindings(entityNo, storeNo, tasks, bindingRevision);
        }

        @Select("""
                <script>
                SELECT t.task_no FROM bty_service_task t JOIN bty_work_order w
                  ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no
                WHERE t.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND t.entity_no=#{entityNo}
                  AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                <choose><when test="taskNos != null">
                  AND t.task_no IN
                  <foreach collection="taskNos" item="no" open="(" separator="," close=")">#{no}</foreach>
                </when><otherwise>AND w.work_order_no=#{workOrderNo}</otherwise></choose>
                </script>
                """)
        List<String> scopedTasks(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo, @Param("taskNos") List<String> taskNos);

        @Select("""
                <script>
                SELECT b.* FROM bty_trade_binding b JOIN bty_service_task t
                  ON t.tenant_no=b.tenant_no AND t.entity_no=b.entity_no AND t.task_no=b.task_no AND t.deleted=0
                JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
                  AND s.submission_no=b.submission_no AND s.deleted=0 AND s.store_no=#{storeNo}
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo}
                  AND b.deleted=0 AND b.task_no IN
                  <foreach collection="taskNos" item="no" open="(" separator="," close=")">#{no}</foreach>
                <choose><when test="revision == null">
                  AND b.binding_revision=t.binding_revision AND s.work_order_no=t.work_order_no
                  ORDER BY b.source_no,b.source_line_ref,b.task_no,b.binding_no
                </when><otherwise>
                  AND b.binding_revision=#{revision} AND (s.work_order_no IS NULL OR s.work_order_no=t.work_order_no)
                  ORDER BY b.task_no,b.binding_no
                </otherwise></choose>
                </script>
                """)
        List<BtyTradeBinding> taskBindings(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("taskNos") List<String> taskNos, @Param("revision") Long revision);

        /** 任务某个绑定版本上的绑定行数；「未结」只经 {@code TaskBindingState.unbound} 判断，别处不直接用它。 */
        @Select(
                """
                SELECT COUNT(*) FROM bty_trade_binding WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND task_no=#{taskNo} AND binding_revision=#{bindingRevision} AND deleted=0
                """)
        long countAtRevision(
                @Param("entityNo") String entityNo,
                @Param("taskNo") String taskNo,
                @Param("bindingRevision") long bindingRevision);

        /**
         * 零售门店订单送审的绑定行（R1、规则 3）：来源 = 门店订单的一行，准入 {@code STORE_SALE}。
         * 调用者先建或锁仲裁行并记分配，再插这一行，最后把任务推到 {@code bindingRevision}。
         */
        default int insertStoreSale(String entityNo, String bindingNo, String submissionNo, String taskNo,
                long bindingRevision, String storeOrderNo, String sourceLineRef, BigDecimal qty, String uom,
                String guardNo) {
            var row = new BtyTradeBinding();
            row.setEntityNo(entityNo);
            row.setBindingNo(bindingNo);
            row.setSubmissionNo(submissionNo);
            row.setTaskNo(taskNo);
            row.setBindingRevision(bindingRevision);
            row.setSourceKind(BtyTradeBinding.SOURCE_STORE_ORDER);
            row.setSourceNo(storeOrderNo);
            row.setSourceLineRef(sourceLineRef);
            row.setQty(qty);
            row.setUom(uom);
            row.setGuardNo(guardNo);
            row.setAdmissionKind(BtyTradeBinding.ADMISSION_STORE_SALE);
            return insert(row);
        }
    }

    /** 主体内规范来源行仲裁；涉及来源先锁guard，再锁工单与任务。 */
    public interface SourceAllocationGuardMapper extends IndustryTableMapper<BtySourceAllocationGuard> {
        /**
         * 零售门店订单一行的仲裁行（R1）：{@code source_qty} = 该行数量，分配从 0 起，由
         * {@link #allocateStoreSaleQuantity} 逐个任务记。同一行已存在时（唯一键冲突）调用者改用 {@link #selectSourceForUpdate}。
         */
        default int insertStoreSale(String entityNo, String guardNo, String storeOrderNo, String sourceLineRef,
                BigDecimal sourceQty, String uom) {
            var row = new BtySourceAllocationGuard();
            row.setEntityNo(entityNo);
            row.setGuardNo(guardNo);
            row.setSourceKind(BtyTradeBinding.SOURCE_STORE_ORDER);
            row.setSourceNo(storeOrderNo);
            row.setSourceLineRef(sourceLineRef);
            row.setSourceQty(sourceQty);
            row.setAllocatedQty(BigDecimal.ZERO);
            row.setUom(uom);
            row.setAdmissionKind(BtyTradeBinding.ADMISSION_STORE_SALE);
            return insert(row);
        }

        /** STORE_SALE 仲裁行加分配；版本不符或超过来源数量返回 0。 */
        @Update(
"""
UPDATE bty_source_allocation_guard SET allocated_qty=allocated_qty+#{incrementQty},
version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND guard_no=#{guardNo} AND deleted=0
AND admission_kind='${@ai.neargo.shop.beauty.entity.BtyTradeBinding@ADMISSION_STORE_SALE}' AND version=#{expectedVersion}
AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},6)
AND allocated_qty+#{incrementQty}<=source_qty
AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
""")
        int allocateStoreSaleQuantity(
                @Param("entityNo") String entityNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 只读取已授权本地事实；不存在的行不提供创建互斥。 */
        @Select(
                """
                SELECT * FROM bty_source_allocation_guard WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND source_kind=#{sourceKind} AND source_no=#{sourceNo} AND source_line_ref=#{sourceLineRef}
                AND deleted=0 FOR UPDATE
                """)
        BtySourceAllocationGuard selectSourceForUpdate(
                @Param("entityNo") String entityNo,
                @Param("sourceKind") String sourceKind,
                @Param("sourceNo") String sourceNo,
                @Param("sourceLineRef") String sourceLineRef);
    }


    /**
     * 预约修订：一次变更一行（TDD-美业预约收口行业库 §2.2、§2.3）。草稿 → 认领（写上变更号与请求键，唯一键防重）→
     * 与资源占用同一事务落定为生效或资源拒绝。只做持久化原语，不校验操作者权限；调用者在行业事务里先锁预约单。
     */
    public interface AppointmentArrangementMapper extends IndustryTableMapper<BtyAppointmentArrangement> {
        /** 预约单仍可变更：占位或已确认；已到店的只能「到店后改」或取消（谁能取消由调用者判断），且还没开单。p = 预约单，#{action} = 这次变更的动作。 */
        String ROOT_OPEN = "(p.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@HELD}','${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}') OR (p.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}'"
                + " AND #{action} IN ('RECEPTION_CHANGE','CANCEL') AND p.work_order_no IS NULL))";

        @Select(
                """
                SELECT * FROM bty_appointment_revision
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND preview_no=#{previewNo} AND deleted=0 FOR UPDATE
                """)
        BtyAppointmentArrangement selectByPreviewForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("previewNo") String previewNo);

        /** 按变更号（出参的 operationNo）取这一版。 */
        @Select(
                """
                SELECT * FROM bty_appointment_revision
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND change_no=#{changeNo} AND deleted=0 FOR UPDATE
                """)
        BtyAppointmentArrangement selectByChangeForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("changeNo") String changeNo);

        /**
         * 草稿认领为这次变更：草稿未过期（取消、爽约不看过期）、预约单仍是调用者核对过的版本且仍可变更；写上预约单号、
         * 修订号、动作、变更号与请求键摘要。同一门店同一动作同一请求键已受理过时唯一键拒绝（抛重复键，调用者按键找原结果）。
         * 认领后仍是草稿，由同一事务里的 {@link #settle} 落定。
         */
        @Update(
                """
                UPDATE bty_appointment_revision r
                JOIN bty_appointment p ON p.tenant_no=r.tenant_no AND p.entity_no=r.entity_no
                  AND p.store_no=r.store_no AND p.appointment_no=#{appointmentNo} AND p.deleted=0
                SET r.appointment_no=#{appointmentNo}, r.arrangement_revision=#{arrangementRevision},
                    r.action=#{action}, r.change_no=#{changeNo}, r.request_key_hash=#{requestKeyHash},
                    r.request_hash=#{requestHash}, r.version=r.version+1, r.updated_by=#{actorNo}, r.updated_at=#{now}
                WHERE r.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND r.entity_no=#{entityNo} AND r.store_no=#{storeNo}
                  AND r.preview_no=#{previewNo} AND r.deleted=0 AND r.status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@DRAFT}'
                  AND r.change_no IS NULL AND r.version=#{expectedVersion}
                  AND (r.expires_at>#{now} OR #{action} IN ('CANCEL','NO_SHOW'))
                  AND p.version=#{rootVersion} AND
                """ + ROOT_OPEN + """

                  AND #{changeNo} IS NOT NULL AND #{action} IS NOT NULL AND #{requestKeyHash} IS NOT NULL
                """)
        int claim(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("previewNo") String previewNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("appointmentNo") String appointmentNo,
                @Param("arrangementRevision") long arrangementRevision,
                @Param("action") String action,
                @Param("changeNo") String changeNo,
                @Param("requestKeyHash") String requestKeyHash,
                @Param("requestHash") String requestHash,
                @Param("rootVersion") long rootVersion,
                @Param("actorNo") String actorNo,
                @Param("now") LocalDateTime now);

        /** 认领了的草稿落定为生效或资源拒绝（拒绝必须带原因码）；可选写上本版的占用号。 */
        @Update(
                """
                UPDATE bty_appointment_revision SET status=#{target}, reject_code=#{rejectCode},
                    hold_no=COALESCE(#{holdNo}, hold_no), version=version+1, updated_by=#{actorNo}, updated_at=#{now}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND change_no=#{changeNo} AND deleted=0
                  AND status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@DRAFT}'
                  AND ((#{target}='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@CONFIRMED}' AND #{rejectCode} IS NULL)
                    OR (#{target}='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@REJECTED}' AND #{rejectCode} IS NOT NULL))
                """)
        int settle(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("changeNo") String changeNo,
                @Param("target") String target,
                @Param("rejectCode") String rejectCode,
                @Param("holdNo") String holdNo,
                @Param("actorNo") String actorNo,
                @Param("now") LocalDateTime now);

        /**
         * 下一个修订号：该预约已有的最大号 + 1。被拒的版本保留自己的号，所以号可以不连续；
         * 哪一版生效看预约单的 {@code current_revision}。调用者已锁预约单。
         */
        @Select(
                """
                SELECT COALESCE(MAX(arrangement_revision), 0) + 1 FROM bty_appointment_revision
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND appointment_no=#{appointmentNo} AND deleted=0
                """)
        long nextRevision(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo);

        /** 新版生效后，同一预约此前生效的各版标为被取代。 */
        @Update(
                """
                UPDATE bty_appointment_revision SET status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@SUPERSEDED}', version=version+1,
                    updated_by=#{actorNo}, updated_at=#{now}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND appointment_no=#{appointmentNo} AND deleted=0 AND status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@CONFIRMED}'
                  AND arrangement_revision<#{currentRevision}
                """)
        int supersedeBefore(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("currentRevision") long currentRevision,
                @Param("actorNo") String actorNo,
                @Param("now") LocalDateTime now);

        /** 后台恢复：过期且没被认领的草稿标为过期（一次最多 {@code limit} 行）。 */
        @Update(
                """
                UPDATE bty_appointment_revision SET status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@EXPIRED}', version=version+1,
                    updated_at=#{now}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND status='${@ai.neargo.shop.beauty.entity.BtyAppointmentArrangement@DRAFT}'
                  AND change_no IS NULL AND deleted=0 AND expires_at<=#{now}
                LIMIT #{limit}
                """)
        int expireDrafts(@Param("now") LocalDateTime now, @Param("limit") int limit);
    }

    /** Scoped reception persistence; authorization remains in services. */
    public interface ReceptionOperationMapper extends IndustryTableMapper<BtyReceptionOperation> {
        /**
         * 撤回刚受理、预约侧没做成的一次性接待（签到、接待异常）：只删仍是「已受理」、没有结果的那一行，
         * 恢复原来「一个事务里失败就不留痕」的效果。只由 {@code ReceptionSteps.discard} 调用。
         */
        @org.apache.ibatis.annotations.Delete(
                """
                DELETE FROM bty_reception_operation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND operation_no=#{operationNo} AND version=#{version}
                  AND phase='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@RECEIVED}' AND result IS NULL
                """)
        int discardReceived(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("operationNo") String operationNo,
                @Param("version") long version);

        @Select(
                """
                SELECT * FROM bty_reception_operation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND operation_no=#{operationNo} AND deleted=0
                """)
        BtyReceptionOperation selectScoped(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("operationNo") String operationNo);

        /** 本店的接待异常，新的在前；{@code open} 只要没了结的。 */
        @Select(
                """
                SELECT * FROM bty_reception_operation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND deleted=0
                AND action='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@RECEPTION_EXCEPTION}'
                AND phase='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@SUCCEEDED}'
                AND (#{appointmentNo} IS NULL OR appointment_no=#{appointmentNo})
                AND (#{open}=FALSE OR JSON_UNQUOTE(JSON_EXTRACT(result,'$.state'))
                    ='${@ai.neargo.shop.beauty.dto.ReceptionExceptionVO@PENDING_REVIEW}')
                ORDER BY id DESC LIMIT #{limit}
                """)
        List<BtyReceptionOperation> selectExceptions(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("appointmentNo") String appointmentNo,
                @Param("open") boolean open,
                @Param("limit") int limit);

        /**
         * Eligibility is filtered before LIMIT; Java still verifies the authoritative binding and
         * intent.
         */
        /**
         * 恢复扫描的候选：只按接待操作自己的条件，按「下次重试、id」翻页（TDD-美业域迁移新库 B-5d）。预约侧能不能恢复
         * 由 {@code AppointmentOperationMapper.receptionRecoverable} 判（预约侧的表不在行业库）。
         */
        @Select(
                """
                SELECT r.* FROM bty_reception_operation r
                WHERE r.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND r.deleted=0 AND r.action='RECEIVE_WALK_IN' AND r.endpoint='BAPI-048'
                  AND r.phase='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@RESOURCE_PENDING}' AND r.next_retry_at<=#{now}
                  AND (r.lease_until IS NULL OR r.lease_until<#{now})
                  AND (r.failure_code IS NULL OR r.failure_code NOT IN
                    ('RESOURCE_RELEASE_REQUIRED','ARRIVAL_REQUIRES_RESCHEDULE'))
                  AND r.appointment_no IS NOT NULL AND r.appointment_operation_no IS NOT NULL
                  AND (#{afterRetryAt} IS NULL OR r.next_retry_at>#{afterRetryAt}
                    OR (r.next_retry_at=#{afterRetryAt} AND r.id>#{afterId}))
                ORDER BY r.next_retry_at ASC,r.id ASC LIMIT #{limit}
                """)
        List<BtyReceptionOperation> selectResourceCandidates(
                @Param("now") LocalDateTime now,
                @Param("afterRetryAt") LocalDateTime afterRetryAt,
                @Param("afterId") Long afterId,
                @Param("limit") int limit);

        @Update(
                """
                UPDATE bty_reception_operation SET lease_until=#{until},version=version+1
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND operation_no=#{operationNo} AND deleted=0 AND version=#{version}
                  AND action='RECEIVE_WALK_IN' AND endpoint='BAPI-048' AND phase='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@RESOURCE_PENDING}'
                  AND next_retry_at<=#{now} AND (lease_until IS NULL OR lease_until<#{now})
                """)
        int claimResource(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("operationNo") String operationNo,
                @Param("version") long version,
                @Param("now") LocalDateTime now,
                @Param("until") LocalDateTime until);

        /**
         * A successful opening is read only through its exact original context and live order
         * parent.
         */
        @Select(
                """
                SELECT o.* FROM bty_reception_operation o
                JOIN bty_work_order w ON w.tenant_no=o.tenant_no AND w.entity_no=o.entity_no
                  AND w.store_no=o.store_no AND w.work_order_no=o.work_order_no AND w.deleted=0
                  AND w.source_reception_operation_no=o.operation_no
                  AND w.identity_kind=o.identity_kind AND w.identity_ref=o.identity_ref
                  AND w.customer_ref=CONCAT(w.identity_kind,':',w.identity_ref)
                WHERE o.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND o.entity_no=#{entityNo} AND o.store_no=#{storeNo}
                  AND o.work_order_no=#{workOrderNo} AND o.operation_no=#{operationNo} AND o.deleted=0
                  AND ((o.action='OPEN_WORK_ORDER' AND o.endpoint IN ('BAPI-052','BAPI-054'))
                    OR (o.action='RECEIVE_WALK_IN' AND o.endpoint='BAPI-048')) AND o.phase='${@ai.neargo.shop.beauty.entity.BtyReceptionOperation@SUCCEEDED}'
                """)
        BtyReceptionOperation selectOpenedForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo,
                @Param("operationNo") String operationNo);

        @Select(
                """
                SELECT * FROM bty_reception_operation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND operation_no=#{operationNo} AND deleted=0 FOR UPDATE
                """)
        BtyReceptionOperation selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("operationNo") String operationNo);
    }

    /** Scoped reception persistence; authorization remains in services. */
    public interface GuestClaimReceiptMapper extends IndustryTableMapper<BtyGuestClaimReceipt> {
    }

    /** 散客登记；只由 {@code GuestRegistrationStore} 使用。 */
    public interface GuestRegistrationMapper extends IndustryTableMapper<IndGuestRegistration> {
        @Select(
                """
                SELECT * FROM ind_guest_registration WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND guest_no=#{guestNo} AND deleted=0 FOR UPDATE
                """)
        IndGuestRegistration selectScopedForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("guestNo") String guestNo);
    }

    /** 顾客的过敏提醒；只由 {@code CustomerAllergyStore} 使用。 */
    public interface CustomerAllergyMapper extends IndustryTableMapper<BtyCustomerAllergy> {
        @Select(
                """
                SELECT * FROM bty_customer_allergy WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND identity_kind=#{kind} AND identity_ref=#{ref} FOR UPDATE
                """)
        BtyCustomerAllergy lock(@Param("entityNo") String entityNo, @Param("kind") String kind,
                @Param("ref") String ref);

        /** 删掉整行：框架自带的删除只打标记，密文还在。 */
        @org.apache.ibatis.annotations.Delete("DELETE FROM bty_customer_allergy WHERE id=#{id}")
        int erase(@Param("id") long id);
    }

    /** 服务单码；只由 {@code WorkOrderPasses} 使用。 */
    public interface WorkOrderPassMapper extends IndustryTableMapper<BtyWorkOrderPass> {
        @Select("SELECT * FROM bty_work_order_pass WHERE code_hash=#{codeHash} AND deleted=0 FOR UPDATE")
        BtyWorkOrderPass lock(@Param("codeHash") String codeHash);
    }

    /** 待确认的加项；只由 {@code ItemProposals} 使用。 */
    public interface ItemProposalMapper extends IndustryTableMapper<BtyItemProposal> {
        @Select("SELECT * FROM bty_item_proposal WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'"
                + " AND proposal_no=#{proposalNo} AND deleted=0 FOR UPDATE")
        BtyItemProposal lock(@Param("proposalNo") String proposalNo);
    }

    /** Scoped reception persistence; authorization remains in services. */
    public interface ArrivalChallengeMapper extends IndustryTableMapper<BtyArrivalChallenge> {
    }
}
