package ai.neargo.shop.beauty.mapper;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyArrivalChallenge;
import ai.neargo.shop.beauty.entity.BtyGuestClaimReceipt;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceStep;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyServiceExecutionFence;
import ai.neargo.shop.beauty.entity.BtyServiceExecutionStockIntent;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtySourceObservation;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.entity.BtyStorePolicyVersion;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.entity.BtyWorkOrderContext;

import ai.neargo.shop.common.config.IndustryTableMapper;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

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
                  AND status IN ('ACTIVE', 'INACTIVE')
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
    }

    /**
     * 政策版本在行业配置修订表 {@code ind_config_revision}（{@code config_kind='STORE_POLICY'}）；只追加、按范围读。
     */
    public interface StorePolicyVersionMapper extends IndustryTableMapper<BtyStorePolicyVersion> {
    }


    /** 预约单；业务事务先锁预约根，再处理项目及安排历史。 */
    public interface AppointmentMapper extends IndustryTableMapper<BtyAppointment> {
        /** 报表（BAPI-119）：窗口内按状态计数；start_at 以 UTC 存 */
        @Select(
                """
                SELECT status AS status, COUNT(*) AS n FROM bty_appointment
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND start_at>=#{from} AND start_at<#{to}
                GROUP BY status
                """)
        java.util.List<java.util.Map<String, Object>> reportStatusCounts(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to);

        /**
         * 报表：到店预约中各人员在当前安排里被指派的项目数（同一项目多条安排只算一次）。
         * 安排取当前那一版预约修订的快照（TDD §2.6 第 7 项：不再另存安排行，同一事实只在快照一处）。
         * 服务先核验门店读权限，SQL 显式限定租户、主体和门店；JSQLParser 无法解析 JSON_TABLE。
         */
        @InterceptorIgnore(dataPermission = "true")
        @Select(
                """
                SELECT j.personnel_no AS personnel_no, COUNT(DISTINCT j.appointment_item_no) AS n
                FROM bty_appointment ap
                JOIN bty_appointment_revision r ON r.tenant_no=ap.tenant_no AND r.entity_no=ap.entity_no
                  AND r.appointment_no=ap.appointment_no AND r.arrangement_revision=ap.current_revision
                  AND r.deleted=0,
                JSON_TABLE(r.snapshot, '$.assignments[*]' COLUMNS (
                  appointment_item_no VARCHAR(32) PATH '$.appointmentItemNo',
                  personnel_no VARCHAR(32) PATH '$.personnelNo')) j
                WHERE ap.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND ap.entity_no=#{entityNo} AND ap.store_no=#{storeNo} AND ap.deleted=0
                AND ap.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}','${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}','${@ai.neargo.shop.beauty.entity.BtyAppointment@COMPLETED}') AND ap.start_at>=#{from} AND ap.start_at<#{to}
                AND j.personnel_no IS NOT NULL
                GROUP BY j.personnel_no ORDER BY n DESC, j.personnel_no LIMIT 200
                """)
        java.util.List<java.util.Map<String, Object>> reportPersonnelCounts(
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

        /** Conversion advances the revision and records the work order number; execution still has not started. */
        @Update(
                """
                UPDATE bty_appointment SET version=version+1,work_order_no=#{workOrderNo},
                  updated_by=#{actorNo},updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                AND appointment_no=#{appointmentNo} AND deleted=0 AND version=#{expectedVersion}
                AND status='ARRIVED' AND checked_in_at IS NOT NULL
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
                UPDATE bty_appointment SET status='ARRIVED', checked_in_at=#{checkedInAt}, version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0 AND
                appointment_no=#{appointmentNo} AND version=#{expectedVersion}
                AND status=#{expectedStatus} AND status='CONFIRMED' AND checked_in_at IS NULL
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
        @Update("UPDATE bty_appointment_item SET status='CANCELLED' WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}"
                + " AND appointment_no=#{appointmentNo} AND status='CONFIRMED' AND deleted=0")
        int cancelConfirmed(@Param("entityNo") String entityNo, @Param("appointmentNo") String appointmentNo);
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
                  AND scope_revision=#{expectedScopeRevision} AND scope_frozen=0 AND status IN ('OPEN','IN_SERVICE')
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
                AND status IN ('OPEN','IN_SERVICE','${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') AND #{actorNo} IS NOT NULL AND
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
                AND scope_revision=#{expectedScopeRevision} AND scope_frozen=0 AND status IN ('OPEN','IN_SERVICE')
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

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_work_order SET status='CLOSED', closed_at=#{closedAt}, version=version+1,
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
                AND (t.scope_revision>#{expectedScopeRevision} OR t.status NOT IN ('DONE','VOIDED')
                OR t.done_qty+t.voided_qty<>t.qty OR (t.status='DONE' AND (t.finished_at IS NULL OR t.done_qty<=0))
                OR (t.finished_at>bty_work_order.finished_at OR t.finished_at>#{closedAt})
                OR (t.status='VOIDED' AND (t.done_qty<>0 OR t.voided_qty<>t.qty))
                OR (t.done_qty>0 AND ((SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=t.entity_no AND b.task_no=t.task_no
                AND b.binding_revision=t.binding_revision AND b.deleted=0 AND b.uom=t.uom)<>t.qty-t.voided_qty
                OR EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=t.entity_no
                AND b.task_no=t.task_no AND b.binding_revision=t.binding_revision AND b.deleted=0 AND
                b.uom<>t.uom)))
                OR (t.status='DONE' AND NOT EXISTS (SELECT 1 FROM bty_service_step present_step
                WHERE present_step.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND present_step.entity_no=t.entity_no
                AND present_step.task_no=t.task_no AND present_step.deleted=0))
                OR (t.status='DONE' AND EXISTS (SELECT 1 FROM bty_service_step s WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'
                AND s.entity_no=t.entity_no AND s.task_no=t.task_no AND s.deleted=0 AND (s.status NOT IN
                ('DONE','SKIPPED') OR (s.status='DONE' AND s.finished_at IS NULL)
                OR s.finished_at>t.finished_at)))
                OR EXISTS (SELECT 1 FROM ind_assignment p WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND
                p.entity_no=t.entity_no AND p.target_type='TASK'
                AND p.target_no=t.task_no AND p.deleted=0 AND (p.ended_at IS NULL OR p.ended_at>#{closedAt}))))
                """)
        int closeFrozenScope(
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
                AND t.status IN ('PENDING','IN_SERVICE','PAUSED') ORDER BY t.id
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

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_service_task SET status=#{targetStatus},
                started_at=CASE WHEN #{targetStatus}='IN_SERVICE' THEN COALESCE(started_at,#{occurredAt}) ELSE
                started_at END,
                version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0 AND
                version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status=#{expectedStatus} AND #{occurredAt} IS NOT NULL
                AND ((status='PENDING' AND #{targetStatus}='IN_SERVICE' AND done_qty=0 AND started_at IS NULL)
                OR (status='PAUSED' AND #{targetStatus}='IN_SERVICE' AND started_at IS NOT NULL AND
                #{occurredAt}>=started_at)
                OR (status='IN_SERVICE' AND #{targetStatus}='PAUSED' AND #{occurredAt}>=started_at)
                OR (status='PENDING' AND #{targetStatus}='VOIDED' AND done_qty=0
                AND voided_qty=qty AND started_at IS NULL))
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN ('OPEN','IN_SERVICE') AND w.scope_frozen=0) AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                AND (#{targetStatus}='VOIDED' OR (qty>voided_qty AND #{expectedBindingRevision}>0
                AND #{expectedBindingRevision}>0
                AND (SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom=bty_service_task.uom)
                =bty_service_task.qty-bty_service_task.voided_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom<>bty_service_task.uom)))
                """)
        int changeStatus(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("expectedStatus") String expectedStatus,
                @Param("targetStatus") String targetStatus,
                @Param("occurredAt") LocalDateTime occurredAt,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 本地范围/版本/前态条件不满足返回0；业务Service必须检查影响行并另验外部权威。 */
        @Update(
                """
                UPDATE bty_service_task SET
                status=CASE WHEN done_qty+#{incrementQty}=qty-voided_qty THEN 'DONE' ELSE status END,
                finished_at=CASE WHEN done_qty+#{incrementQty}=qty-voided_qty THEN #{finishedAt} ELSE finished_at
                END,
                done_qty=done_qty+#{incrementQty}, version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND task_no=#{taskNo} AND deleted=0 AND
                version=#{expectedVersion} AND binding_revision=#{expectedBindingRevision}
                AND status='IN_SERVICE' AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},6)
                AND done_qty+#{incrementQty}<=qty-voided_qty
                AND started_at IS NOT NULL AND #{finishedAt}>=started_at
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN ('OPEN','IN_SERVICE') AND w.scope_frozen=0) AND #{expectedBindingRevision}>0
                AND (SELECT COALESCE(SUM(b.qty),0) FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom=bty_service_task.uom)
                =bty_service_task.qty-bty_service_task.voided_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.task_no=bty_service_task.task_no
                AND b.binding_revision=#{expectedBindingRevision} AND b.deleted=0 AND b.uom<>bty_service_task.uom)
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                AND (done_qty+#{incrementQty}<qty-voided_qty OR (EXISTS (SELECT 1 FROM bty_service_step present_step
                WHERE present_step.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND present_step.entity_no=#{entityNo}
                AND present_step.task_no=#{taskNo} AND present_step.deleted=0)
                AND NOT EXISTS (SELECT 1 FROM bty_service_step s
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.task_no=#{taskNo} AND s.deleted=0
                AND (s.status NOT IN ('DONE','SKIPPED') OR (s.status='DONE' AND s.finished_at IS NULL)
                OR s.finished_at>#{finishedAt}))))
                """)
        int recordCompletion(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedBindingRevision") long expectedBindingRevision,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("finishedAt") LocalDateTime finishedAt,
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
                AND status IN ('PENDING','IN_SERVICE','PAUSED') AND #{newBindingRevision}>binding_revision
                AND qty>voided_qty
                AND EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                AND w.work_order_no=bty_service_task.work_order_no AND w.deleted=0
                AND bty_service_task.scope_revision<=w.scope_revision
                AND w.status IN ('OPEN','IN_SERVICE') AND w.scope_frozen=0) AND #{newBindingRevision}>0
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
        @Update(
                """
                UPDATE bty_service_step s
                JOIN bty_service_task t ON t.tenant_no=s.tenant_no AND t.entity_no=s.entity_no AND
                t.task_no=s.task_no
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND
                w.work_order_no=t.work_order_no
                LEFT JOIN bty_service_step earlier_step ON earlier_step.tenant_no=s.tenant_no AND
                earlier_step.entity_no=s.entity_no
                AND earlier_step.task_no=s.task_no AND earlier_step.deleted=0 AND
                earlier_step.sequence_no<s.sequence_no
                AND earlier_step.status NOT IN ('DONE','SKIPPED')
                SET s.status='DONE', s.finished_at=#{finishedAt}, s.result_snapshot=#{resultSnapshot},
                s.version=s.version+1, s.updated_by=#{actorNo}, s.updated_at=#{updatedAt}
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.step_no=#{stepNo} AND s.task_no=#{taskNo}
                AND s.deleted=0 AND s.version=#{expectedVersion} AND s.status='${@ai.neargo.shop.beauty.entity.BtyServiceStep@IN_PROGRESS}'
                AND s.started_at IS NOT NULL AND #{finishedAt}>=s.started_at AND earlier_step.id IS NULL
                AND t.deleted=0 AND t.status='IN_SERVICE' AND t.scope_revision<=w.scope_revision
                AND w.deleted=0 AND w.store_no=#{storeNo} AND w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE')
                AND #{resultSnapshot} IS NOT NULL AND JSON_VALID(#{resultSnapshot}) AND #{actorNo} IS NOT NULL AND
                LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int completeStep(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("stepNo") String stepNo,
                @Param("taskNo") String taskNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("finishedAt") LocalDateTime finishedAt,
                @Param("resultSnapshot") String resultSnapshot,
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
                OR (blocking_step.sequence_no<s.sequence_no AND blocking_step.status NOT IN ('${@ai.neargo.shop.beauty.entity.BtyServiceStep@DONE}','SKIPPED')))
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
                SET p.ended_at=#{endedAt}, p.handover_reason=#{reason}, p.status='ENDED', p.version=p.version+1,
                p.updated_by=#{actorNo}, p.updated_at=#{updatedAt}
                WHERE p.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND p.entity_no=#{entityNo} AND p.assignment_no=#{participationNo}
                AND p.deleted=0 AND p.version=#{expectedVersion} AND p.ended_at IS NULL AND #{endedAt}>=p.started_at
                AND t.deleted=0 AND w.deleted=0 AND w.store_no=#{storeNo}
                AND w.status IN ('OPEN','IN_SERVICE','${@ai.neargo.shop.beauty.entity.BtyWorkOrder@SERVICE_FINISHED}') AND #{actorNo} IS NOT NULL AND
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
    }


    /** 提交与恢复意图；外部权威结果由业务Service验证，不持锁调用外部。 */
    public interface ServiceSubmissionMapper extends IndustryTableMapper<BtyServiceSubmission> {
        /** START has its own discriminator and CAS; legacy schema2/3 recovery never consumes it. */
        @Update(
                """
                UPDATE bty_service_submission SET status=#{status},failure_code=#{reason},next_retry_at=#{retryAt},
                  version=version+1,updated_at=#{now},updated_by=#{actor}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo}
                  AND submission_no=#{submissionNo} AND version=#{expectedVersion} AND deleted=0
                  AND action='START' AND payload_hash=#{payloadHash}
                  AND JSON_UNQUOTE(JSON_EXTRACT(frozen_command,'$.schema'))='START_MANUAL_V1'
                  AND JSON_UNQUOTE(JSON_EXTRACT(frozen_command,'$.intent.binding.executionNo'))=#{executionNo}
                  AND JSON_UNQUOTE(JSON_EXTRACT(frozen_command,'$.bindingHash'))=#{bindingHash}
                  AND status IN ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_PENDING}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_PREPARED}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_SUSPENDED}')
                """)
        int completeExecutionOriginal(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("executionNo") String executionNo,
                @Param("bindingHash") String bindingHash,
                @Param("payloadHash") String payloadHash,
                @Param("status") String status,
                @Param("reason") String reason,
                @Param("retryAt") LocalDateTime retryAt,
                @Param("now") LocalDateTime now,
                @Param("actor") String actor);

        /** A completed contradiction suspends the exact START in the observation transaction. */
        default int suspendExecutionOriginal(String entityNo, String storeNo, String submissionNo,
                long expectedVersion, String executionNo, String bindingHash, String payloadHash,
                String reason, LocalDateTime now, String actor) {
            return completeExecutionOriginal(entityNo, storeNo, submissionNo, expectedVersion, executionNo,
                    bindingHash, payloadHash, BtyServiceTask.EXECUTION_SUSPENDED, reason, now, now, actor);
        }

        /**
         * Keyset traversal stays inside one read-only RR manifest up to its captured maximum. 账单清单含零售门店订单送审
         * （{@code Action.TRADE}，TDD-美业结账改走零售门店订单 S6），由账单按动作分支读。
         */
        @Select(
                """
                SELECT COALESCE(MAX(s.id),0) FROM bty_service_submission s JOIN bty_work_order w
                  ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no AND w.store_no=s.store_no
                  AND w.work_order_no=s.work_order_no AND w.deleted=0
                WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND s.work_order_no=#{workOrderNo} AND s.deleted=0
                  AND s.action IN ('SUBMIT_SOURCE','ADD_SOURCE',${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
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
                  AND s.action IN ('SUBMIT_SOURCE','ADD_SOURCE',${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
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

        /**
         * The root lock serializes pending selection overlap checks before any owner write. 零售门店订单送审
         * （{@code BtyServiceSubmission.Action}）交易进度仍占着任务的（{@code TradeState.ACTIVE}）也算在内（R7）。
         */
        @Select(
                """
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND work_order_no=#{workOrderNo} AND deleted=0
                  AND ((action IN ('SUBMIT_SOURCE','ADD_SOURCE') AND status IN ('RECEIVED','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','RECOVERING'))
                    OR (action IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                      AND trade_state IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$TradeState@ACTIVE_SQL})))
                ORDER BY id
                """)
        List<BtyServiceSubmission> selectActiveForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /**
         * A short lease fences local completion; it never grants an owner or consumer permission.
         */
        @Update(
"""
UPDATE bty_service_submission s SET status='RECOVERING',next_retry_at=#{leaseUntil},
  version=version+1,updated_by=#{actorNo},updated_at=#{now}
WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
  AND s.submission_no=#{submissionNo} AND s.deleted=0 AND s.version=#{expectedVersion}
  AND s.action IN ('SUBMIT_SOURCE','ADD_SOURCE')
  AND (JSON_EXTRACT(s.frozen_command,'$.schemaVersion')=2 OR
    (JSON_EXTRACT(s.frozen_command,'$.schemaVersion')=3
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.admissionKind'))='MANUAL_OFFLINE'
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.sourceMode')) IN ('MANUAL_PREPARE','MANUAL_EXISTING')
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.party.kind')) IN ('USER','GUEST')))
  AND (s.status IN ('RECEIVED','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}') OR
    (s.status='RECOVERING' AND s.next_retry_at<=#{now}))
  AND #{leaseUntil}>#{now}
  AND EXISTS (SELECT 1 FROM bty_work_order w WHERE w.tenant_no=s.tenant_no
    AND w.entity_no=s.entity_no AND w.store_no=s.store_no AND w.work_order_no=s.work_order_no
    AND w.deleted=0)
""")
        int claimSourceRecovery(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("now") LocalDateTime now,
                @Param("leaseUntil") LocalDateTime leaseUntil,
                @Param("actorNo") String actorNo);

        /** Explicit null assignments clear retry/failure fields on one exact leased completion. */
        @Update(
"""
UPDATE bty_service_submission s SET status=#{targetStatus},failure_code=#{failureCode},
  next_retry_at=#{nextRetryAt},version=version+1,updated_by=#{actorNo},updated_at=#{now}
WHERE s.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo}
  AND s.submission_no=#{submissionNo} AND s.deleted=0 AND s.version=#{leaseVersion}
  AND s.status='RECOVERING' AND s.action IN ('SUBMIT_SOURCE','ADD_SOURCE')
  AND (JSON_EXTRACT(s.frozen_command,'$.schemaVersion')=2 OR
    (JSON_EXTRACT(s.frozen_command,'$.schemaVersion')=3
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.admissionKind'))='MANUAL_OFFLINE'
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.sourceMode')) IN ('MANUAL_PREPARE','MANUAL_EXISTING')
     AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.party.kind')) IN ('USER','GUEST')))
  AND ((#{targetStatus}='${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}' AND #{nextRetryAt}>#{now} AND #{failureCode} IS NOT NULL)
    OR (#{targetStatus}='BOUND' AND #{nextRetryAt} IS NULL AND #{failureCode} IS NULL)
    OR (#{targetStatus}='REJECTED' AND #{nextRetryAt} IS NULL AND #{failureCode} IS NOT NULL))
  AND EXISTS (SELECT 1 FROM bty_work_order w WHERE w.tenant_no=s.tenant_no
    AND w.entity_no=s.entity_no AND w.store_no=s.store_no AND w.work_order_no=s.work_order_no
    AND w.deleted=0)
""")
        int finishSourceRecovery(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo,
                @Param("leaseVersion") long leaseVersion,
                @Param("targetStatus") String targetStatus,
                @Param("failureCode") String failureCode,
                @Param("nextRetryAt") LocalDateTime nextRetryAt,
                @Param("now") LocalDateTime now,
                @Param("actorNo") String actorNo);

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

        /** 只读取已授权本地事实；不存在的行不提供创建互斥。 */
        /** 与 {@link #selectScopedForUpdate} 同条件、不加锁（交易事务里不能锁行业表，B-5d）。 */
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

        /** 只读取已授权本地事实；不存在的行不提供创建互斥。旧的恢复扫描：不收零售门店订单送审（R7），它们由交易进度推动。 */
        @Select(
                """
                <script>
                SELECT * FROM bty_service_submission WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                AND store_no=#{storeNo} AND deleted=0 AND status IN ('RECEIVED','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','RECOVERING')
                AND action NOT IN (${@ai.neargo.shop.beauty.entity.BtyServiceSubmission$Action@TRADE_SQL})
                AND next_retry_at IS NOT NULL AND next_retry_at &lt;= #{now}
                AND (work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo} AND w.deleted=0
                AND w.work_order_no=bty_service_submission.work_order_no))
                ORDER BY next_retry_at, id
                LIMIT <choose><when test="limit &gt; 0 and limit &lt;=
                100">#{limit}</when><otherwise>0</otherwise></choose>
                FOR UPDATE SKIP LOCKED
                </script>
                """)
        List<BtyServiceSubmission> selectDueForUpdate(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("now") LocalDateTime now,
                @Param("limit") int limit);

        /** 范围或版本不符返回0；标量SQL显式写审计，Service须检查结果与外部证明。 */
        @Update(
                """
                UPDATE bty_service_submission SET status=#{targetStatus}, next_retry_at=#{nextRetryAt},
                failure_code=#{failureCode}, version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND deleted=0
                AND submission_no=#{submissionNo} AND version=#{expectedVersion} AND status=#{expectedStatus}
                AND ((status='RECEIVED' AND #{targetStatus} IN ('RECEIVED','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','REJECTED'))
                OR (status='${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}' AND #{targetStatus} IN
                ('${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','RECOVERING','BOUND','REJECTED'))
                OR (status='RECOVERING' AND #{targetStatus} IN
                ('RECOVERING','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','BOUND','REJECTED')))
                AND ((#{targetStatus} IN ('RECEIVED','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SOURCE_PENDING}','RECOVERING') AND
                CAST(#{nextRetryAt} AS DATETIME(3))>CAST(#{updatedAt} AS DATETIME(3)))
                OR (#{targetStatus} IN ('BOUND','REJECTED') AND #{nextRetryAt} IS NULL))
                AND (#{targetStatus}<>'REJECTED' OR (#{failureCode} IS NOT NULL AND
                LENGTH(TRIM(#{failureCode}))>0))
                AND (#{targetStatus}<>'BOUND' OR #{failureCode} IS NULL)
                AND (work_order_no IS NULL OR EXISTS (SELECT 1 FROM bty_work_order w
                WHERE w.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND w.entity_no=#{entityNo} AND w.store_no=#{storeNo} AND w.deleted=0
                AND w.work_order_no=bty_service_submission.work_order_no))
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int advanceProgress(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("submissionNo") String submissionNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedStatus") String expectedStatus,
                @Param("targetStatus") String targetStatus,
                @Param("nextRetryAt") LocalDateTime nextRetryAt,
                @Param("failureCode") String failureCode,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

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
                trade_paid_minor=COALESCE(#{paidMinor},trade_paid_minor),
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
                UPDATE bty_service_submission SET trade_paid_minor=COALESCE(#{paidMinor},trade_paid_minor),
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
    }

    /** 不可变来源绑定历史；从双父链确认范围，按版本批读。 */
    public interface TradeBindingMapper extends IndustryTableMapper<BtyTradeBinding> {
        /**
         * Only the task's current pointer and both exact live parents authorize a binding
         * projection.
         */
        @Select(
                """
                SELECT b.* FROM bty_trade_binding b JOIN bty_service_task t
                  ON t.tenant_no=b.tenant_no AND t.entity_no=b.entity_no AND t.task_no=b.task_no
                  AND t.binding_revision=b.binding_revision AND t.deleted=0
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no
                  AND w.work_order_no=t.work_order_no AND w.deleted=0
                JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
                  AND s.submission_no=b.submission_no AND s.work_order_no=w.work_order_no
                  AND s.store_no=w.store_no AND s.deleted=0
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND w.store_no=#{storeNo}
                  AND w.work_order_no=#{workOrderNo} AND b.deleted=0
                ORDER BY b.source_no,b.source_line_ref,b.task_no,b.binding_no
                """)
        List<BtyTradeBinding> selectCurrentForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        /** 只读取已授权本地事实；不存在的行不提供创建互斥。 */
        @Select(
                """
                <script>
                SELECT b.* FROM bty_trade_binding b
                JOIN bty_service_task t ON t.tenant_no=b.tenant_no AND t.entity_no=b.entity_no AND
                t.task_no=b.task_no
                JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND
                w.work_order_no=t.work_order_no
                JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
                AND s.submission_no=b.submission_no
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.deleted=0 AND t.deleted=0 AND
                w.deleted=0
                AND s.deleted=0 AND w.store_no=#{storeNo} AND s.store_no=#{storeNo}
                AND (s.work_order_no IS NULL OR s.work_order_no=w.work_order_no) AND
                b.binding_revision=#{bindingRevision}
                <choose><when test="taskNos != null and !taskNos.isEmpty()">
                AND b.task_no IN <foreach collection="taskNos" item="task" open="(" separator=","
                close=")">#{task}</foreach>
                </when><otherwise>AND 1=0</otherwise></choose>
                ORDER BY b.task_no, b.binding_no
                </script>
                """)
        List<BtyTradeBinding> selectByTaskRevisions(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNos") List<String> taskNos,
                @Param("bindingRevision") long bindingRevision);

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
         * 零售门店订单送审的绑定行（R1、规则 3）：来源 = 门店订单的一行，准入 {@code STORE_SALE}，来源版本、摘要、
         * 手工来源与顾客字段都为空。调用者先建或锁仲裁行并记分配，再插这一行，最后把任务推到 {@code bindingRevision}。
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

        @Update(
"""
UPDATE bty_source_allocation_guard g SET allocated_qty=allocated_qty+#{incrementQty},
  version=version+1,updated_by=#{actorNo},updated_at=#{updatedAt}
WHERE g.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND g.entity_no=#{entityNo} AND g.guard_no=#{guardNo} AND g.deleted=0
  AND g.version=#{expectedVersion} AND g.manual_source_revision=#{sourceRevision}
  AND g.manual_source_hash=#{sourceHash} AND g.source_kind='STORE_ORDER' AND g.uom='COUNT'
  AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},0)
  AND g.allocated_qty+#{incrementQty}<=g.source_qty
  AND g.allocated_qty+#{incrementQty}<=#{netQuantity}
  AND EXISTS (SELECT 1 FROM bty_source_observation o WHERE o.tenant_no=g.tenant_no
    AND o.entity_no=g.entity_no AND o.store_no=#{storeNo} AND o.source_kind=g.source_kind
AND o.source_no=g.source_no AND o.deleted=0 AND o.admission_kind='MANUAL_OFFLINE' AND
    g.admission_kind='MANUAL_OFFLINE' AND o.manual_state='READY'
    AND o.customer_kind=g.customer_kind AND o.buyer_no <=> g.buyer_no AND o.guest_no <=> g.guest_no
    AND o.identity_revision <=> g.identity_revision
    AND o.manual_epoch=#{epoch} AND o.manual_revision=#{sourceRevision}
    AND o.manual_hash=#{sourceHash} AND o.manual_verified_revision=o.manual_revision
    AND o.manual_verified_hash=o.manual_hash)
""")
        int allocateManualObservedQuantity(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("sourceRevision") long sourceRevision,
                @Param("sourceHash") String sourceHash,
                @Param("epoch") long epoch,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("netQuantity") BigDecimal netQuantity,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /**
         * The already locked observation fences the net quantity ceiling without erasing held
         * history.
         */
        @Update(
"""
UPDATE bty_source_allocation_guard g SET allocated_qty=allocated_qty+#{incrementQty},
  version=version+1,updated_by=#{actorNo},updated_at=#{updatedAt}
WHERE g.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND g.entity_no=#{entityNo} AND g.guard_no=#{guardNo} AND g.deleted=0
  AND g.admission_kind='LEGACY_FUNDED' AND g.version=#{expectedVersion} AND g.source_revision=#{sourceRevision}
  AND g.source_hash=#{sourceHash} AND g.source_kind='STORE_ORDER' AND g.uom='COUNT'
  AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},0)
  AND g.allocated_qty+#{incrementQty}<=g.source_qty
  AND g.allocated_qty+#{incrementQty}<=#{netQuantity}
  AND EXISTS (SELECT 1 FROM bty_source_observation o WHERE o.tenant_no=g.tenant_no
    AND o.entity_no=g.entity_no AND o.store_no=#{storeNo} AND o.source_kind=g.source_kind
    AND o.source_no=g.source_no AND o.deleted=0 AND o.admission_kind='LEGACY_FUNDED' AND o.state='READY'
    AND o.observation_epoch=#{epoch} AND o.source_revision=#{sourceRevision}
    AND o.source_hash=#{sourceHash} AND o.verified_revision=o.source_revision
    AND o.verified_hash=o.source_hash)
""")
        int allocateObservedQuantity(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("sourceRevision") long sourceRevision,
                @Param("sourceHash") String sourceHash,
                @Param("epoch") long epoch,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("netQuantity") BigDecimal netQuantity,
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

        /** 范围或版本不符返回0；标量SQL显式写审计，Service须检查结果与外部证明。 */
        @Update(
"""
UPDATE bty_source_allocation_guard SET allocated_qty=allocated_qty+#{incrementQty},
version=version+1,
updated_by=#{actorNo}, updated_at=#{updatedAt}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND guard_no=#{guardNo} AND deleted=0
AND admission_kind='LEGACY_FUNDED' AND version=#{expectedVersion} AND source_revision=#{expectedSourceRevision}
AND #{incrementQty}>0 AND #{incrementQty}=ROUND(#{incrementQty},6)
AND allocated_qty+#{incrementQty}<=source_qty
AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
""")
        int allocateQuantity(
                @Param("entityNo") String entityNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedSourceRevision") long expectedSourceRevision,
                @Param("incrementQty") BigDecimal incrementQty,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 范围或版本不符返回0；标量SQL显式写审计，Service须检查结果与外部证明。 */
        @Update(
                """
                UPDATE bty_source_allocation_guard SET allocated_qty=allocated_qty-#{releaseQty},
                version=version+1,
                updated_by=#{actorNo}, updated_at=#{updatedAt}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND guard_no=#{guardNo} AND deleted=0
                AND version=#{expectedVersion} AND #{releaseQty}>0 AND #{releaseQty}=ROUND(#{releaseQty},6)
                AND #{releaseQty}<=allocated_qty
                AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b
                LEFT JOIN bty_service_task t ON t.tenant_no=b.tenant_no AND t.entity_no=b.entity_no AND
                t.task_no=b.task_no
                LEFT JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no
                AND w.work_order_no=t.work_order_no
                LEFT JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
                AND s.submission_no=b.submission_no
                WHERE b.tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND b.entity_no=#{entityNo} AND b.guard_no=#{guardNo}
                AND (t.id IS NULL OR w.id IS NULL OR s.id IS NULL OR t.deleted<>0 OR w.deleted<>0 OR s.deleted<>0
                OR b.source_kind<>bty_source_allocation_guard.source_kind
                OR b.source_no<>bty_source_allocation_guard.source_no
                OR b.source_line_ref<>bty_source_allocation_guard.source_line_ref OR
                b.uom<>bty_source_allocation_guard.uom
                OR b.source_revision>bty_source_allocation_guard.source_revision
                OR w.store_no<>s.store_no OR (s.work_order_no IS NOT NULL AND s.work_order_no<>w.work_order_no)
                OR t.status<>'VOIDED' OR t.done_qty<>0 OR t.voided_qty<>t.qty OR t.started_at IS NOT NULL
                OR s.status NOT IN ('BOUND','REJECTED')))
                AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
                """)
        int releaseUnconsumedQuantity(
                @Param("entityNo") String entityNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("releaseQty") BigDecimal releaseQty,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        /** 范围或版本不符返回0；标量SQL显式写审计，Service须检查结果与外部证明。 */
        @Update(
"""
UPDATE bty_source_allocation_guard SET manual_source_revision=#{newSourceRevision},
source_qty=#{newSourceQty},
manual_source_hash=#{sourceHash}, version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
WHERE admission_kind='MANUAL_OFFLINE' AND tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND guard_no=#{guardNo}
    AND deleted=0
AND version=#{expectedVersion} AND manual_source_revision=#{expectedSourceRevision}
AND #{newSourceRevision}>manual_source_revision AND #{newSourceQty}>=allocated_qty
AND #{newSourceQty}=ROUND(#{newSourceQty},6) AND #{sourceHash} IS NOT NULL AND
LENGTH(#{sourceHash})=64
AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
""")
        int refreshManualSnapshot(
                @Param("entityNo") String entityNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedSourceRevision") long expectedSourceRevision,
                @Param("newSourceRevision") long newSourceRevision,
                @Param("newSourceQty") BigDecimal newSourceQty,
                @Param("sourceHash") String sourceHash,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);

        @Update(
"""
UPDATE bty_source_allocation_guard SET source_revision=#{newSourceRevision},
source_qty=#{newSourceQty},
source_hash=#{sourceHash}, version=version+1, updated_by=#{actorNo}, updated_at=#{updatedAt}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo} AND guard_no=#{guardNo} AND deleted=0
AND admission_kind='LEGACY_FUNDED' AND version=#{expectedVersion} AND source_revision=#{expectedSourceRevision}
AND #{newSourceRevision}>source_revision AND #{newSourceQty}>=allocated_qty
AND #{newSourceQty}=ROUND(#{newSourceQty},6) AND #{sourceHash} IS NOT NULL AND
LENGTH(#{sourceHash})=64
AND #{actorNo} IS NOT NULL AND LENGTH(TRIM(#{actorNo}))>0 AND #{updatedAt} IS NOT NULL
""")
        int refreshSourceSnapshot(
                @Param("entityNo") String entityNo,
                @Param("guardNo") String guardNo,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedSourceRevision") long expectedSourceRevision,
                @Param("newSourceRevision") long newSourceRevision,
                @Param("newSourceQty") BigDecimal newSourceQty,
                @Param("sourceHash") String sourceHash,
                @Param("actorNo") String actorNo,
                @Param("updatedAt") LocalDateTime updatedAt);
    }


    /**
     * 预约修订：一次变更一行（TDD-美业预约收口行业库 §2.2、§2.3）。草稿 → 认领（写上变更号与请求键，唯一键防重）→
     * 与资源占用同一事务落定为生效或资源拒绝。只做持久化原语，不校验操作者权限；调用者在行业事务里先锁预约单。
     */
    public interface AppointmentArrangementMapper extends IndustryTableMapper<BtyAppointmentArrangement> {
        /** 预约单仍可变更：占位或已确认；已到店的只能「到店后改」且还没开单。p = 预约单，#{action} = 这次变更的动作。 */
        String ROOT_OPEN = "(p.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@HELD}','${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}') OR (p.status='${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}'"
                + " AND #{action}='RECEPTION_CHANGE' AND p.work_order_no IS NULL))";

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
                  AND phase='RECEIVED' AND result IS NULL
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
                    OR (o.action='RECEIVE_WALK_IN' AND o.endpoint='BAPI-048')) AND o.phase='SUCCEEDED'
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

    /** Scoped reception persistence; authorization remains in services. */
    public interface ArrivalChallengeMapper extends IndustryTableMapper<BtyArrivalChallenge> {
    }
    /** Canonical observation identity is shared across every local work order. */
    public interface SourceObservationMapper extends IndustryTableMapper<BtySourceObservation> {
        @Select(
                """
                SELECT * FROM bty_source_observation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND source_kind='STORE_ORDER' AND source_no=#{sourceNo} AND deleted=0
                """)
        BtySourceObservation selectCanonical(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("sourceNo") String sourceNo);

        @Select(
                """
                SELECT * FROM bty_source_observation WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND source_kind='STORE_ORDER' AND source_no=#{sourceNo} AND deleted=0 FOR UPDATE
                """)
        BtySourceObservation selectCanonicalForUpdate(
                @Param("entityNo") String entityNo, @Param("sourceNo") String sourceNo);

        /** Called only while holding the canonical row lock; explicitly clears nullable fields. */
        @Update(
"""
UPDATE bty_source_observation SET observation_epoch=#{row.observationEpoch},state=#{row.state},
  source_revision=#{row.sourceRevision},source_hash=#{row.sourceHash},
  verified_revision=#{row.verifiedRevision},verified_hash=#{row.verifiedHash},
  verified_lines=#{row.verifiedLines},verified_at=#{row.verifiedAt},observed_at=#{row.observedAt},
  failure_code=#{row.failureCode},version=version+1,
  updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
  AND source_kind='STORE_ORDER' AND source_no=#{row.sourceNo}
  AND checkout_caller='BEAUTY' AND checkout_operation_no=#{row.checkoutOperationNo}
  AND order_no=#{row.orderNo} AND buyer_no=#{row.buyerNo}
  AND version=#{expectedVersion} AND deleted=0 AND admission_kind='LEGACY_FUNDED'
""")
        int completeObservation(
                @Param("row") BtySourceObservation row,
                @Param("expectedVersion") long expectedVersion);

        @Select(
"""
SELECT (EXISTS (SELECT 1 FROM bty_trade_binding WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
  AND source_kind='STORE_ORDER' AND source_no=#{sourceNo}) OR EXISTS
  (SELECT 1 FROM bty_source_allocation_guard WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
  AND source_kind='STORE_ORDER' AND source_no=#{sourceNo}))
""")
        boolean hasAllocations(
                @Param("entityNo") String entityNo, @Param("sourceNo") String sourceNo);

        /**
         * The single mode-changing CAS repeats every local eligibility predicate under the
         * observation root.
         */
        @Update(
"""
UPDATE bty_source_observation SET admission_kind='MANUAL_OFFLINE',customer_kind=#{row.customerKind},
  guest_no=#{row.guestNo},identity_revision=#{row.identityRevision},
  observation_epoch=observation_epoch+1,manual_epoch=1,manual_state='UNKNOWN',
  manual_failure_code='SOURCE_OBSERVATION_IN_FLIGHT',version=version+1,
  updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
  AND source_kind='STORE_ORDER' AND source_no=#{row.sourceNo} AND checkout_caller='BEAUTY'
  AND checkout_operation_no=#{row.checkoutOperationNo} AND order_no=#{row.orderNo}
  AND buyer_no=#{row.buyerNo} AND customer_kind IS NULL AND guest_no IS NULL AND identity_revision IS NULL
  AND deleted=0 AND admission_kind='LEGACY_FUNDED' AND state='UNKNOWN'
  AND version=#{expectedVersion} AND observation_epoch=#{expectedFinancialEpoch}
AND source_revision IS NULL AND source_hash IS NULL AND verified_revision IS NULL AND verified_hash IS NULL
    AND verified_lines IS NULL AND verified_at IS NULL AND manual_epoch IS NULL AND manual_state IS NULL AND
    manual_observed_at IS NULL AND manual_failure_code IS NULL AND manual_revision IS NULL AND manual_hash IS
    NULL AND manual_verified_revision IS NULL AND manual_verified_hash IS NULL AND manual_verified_lines IS
    NULL AND manual_verified_at IS NULL AND manual_admission_revision IS NULL AND manual_admission_state IS
    NULL
AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no=bty_source_observation.tenant_no AND
    b.entity_no=bty_source_observation.entity_no AND b.source_kind=bty_source_observation.source_kind AND
    b.source_no=bty_source_observation.source_no) AND NOT EXISTS (SELECT 1 FROM bty_source_allocation_guard g
    WHERE g.tenant_no=bty_source_observation.tenant_no AND g.entity_no=bty_source_observation.entity_no AND
    g.source_kind=bty_source_observation.source_kind AND g.source_no=bty_source_observation.source_no)
""")
        int adoptManualPlaceholder(
                @Param("row") BtySourceObservation row,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedFinancialEpoch") long epoch);

        /**
         * Exact typed party, original coordinates, version and latest manual ticket fence
         * completion.
         */
        @Update(
"""
UPDATE bty_source_observation SET manual_epoch=#{row.manualEpoch},manual_state=#{row.manualState},
  manual_observed_at=#{row.manualObservedAt},manual_failure_code=#{row.manualFailureCode},
  manual_revision=#{row.manualRevision},manual_hash=#{row.manualHash},
  manual_verified_revision=#{row.manualVerifiedRevision},manual_verified_hash=#{row.manualVerifiedHash},
  manual_verified_lines=#{row.manualVerifiedLines},manual_verified_at=#{row.manualVerifiedAt},
  manual_admission_revision=#{row.manualAdmissionRevision},manual_admission_state=#{row.manualAdmissionState},
  version=version+1,updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
  AND source_kind='STORE_ORDER' AND source_no=#{row.sourceNo} AND checkout_caller='BEAUTY'
  AND checkout_operation_no=#{row.checkoutOperationNo} AND order_no=#{row.orderNo}
  AND admission_kind='MANUAL_OFFLINE' AND customer_kind=#{row.customerKind}
  AND buyer_no <=> #{row.buyerNo} AND guest_no <=> #{row.guestNo}
  AND identity_revision <=> #{row.identityRevision} AND version=#{expectedVersion}
  AND manual_epoch=#{row.manualEpoch} AND deleted=0
""")
        int completeManualObservation(
                @Param("row") BtySourceObservation row,
                @Param("expectedVersion") long expectedVersion);

        @Update(
"""
UPDATE bty_source_observation SET manual_epoch=manual_epoch+1,manual_state='UNKNOWN',
  manual_observed_at=NULL,manual_failure_code='SOURCE_OBSERVATION_IN_FLIGHT',
  version=version+1,updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
  AND source_kind='STORE_ORDER' AND source_no=#{row.sourceNo} AND checkout_caller='BEAUTY'
  AND checkout_operation_no=#{row.checkoutOperationNo} AND order_no=#{row.orderNo}
  AND admission_kind='MANUAL_OFFLINE' AND customer_kind=#{row.customerKind}
  AND buyer_no <=> #{row.buyerNo} AND guest_no <=> #{row.guestNo}
  AND identity_revision <=> #{row.identityRevision} AND version=#{expectedVersion}
  AND manual_epoch=#{row.manualEpoch} AND deleted=0
""")
        int claimManualObservation(
                @Param("row") BtySourceObservation row,
                @Param("expectedVersion") long expectedVersion);
    }

    /** Permanent originals are discovered only after the canonical source observation is locked. */
    public interface ServiceExecutionFenceMapper extends IndustryTableMapper<BtyServiceExecutionFence> {
        /**
         * Due-time/id ordering plus durable claim leases prevent one unavailable original starving
         * later rows.
         */
        @Select(
                """
                SELECT * FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND deleted=0
                  AND #{limit} BETWEEN 1 AND 100
                  AND intent_state IN ('FROZEN','${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_PENDING}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@PREPARED_OBSERVED}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SUSPEND_REQUESTED}')
                  AND (observed_grant_state IS NULL OR observed_grant_state NOT IN ('RELEASED','FULFILLED'))
                  AND (next_retry_at IS NULL OR next_retry_at<=#{now})
                  AND (#{afterId}=0 OR
                    (#{afterRetryAt} IS NULL AND (next_retry_at IS NOT NULL OR id>#{afterId})) OR
                    (#{afterRetryAt} IS NOT NULL AND (next_retry_at>#{afterRetryAt} OR
                      (next_retry_at=#{afterRetryAt} AND id>#{afterId}))))
                ORDER BY next_retry_at,id LIMIT #{limit}
                """)
        List<BtyServiceExecutionFence> pendingExecutions(
                @Param("now") LocalDateTime now,
                @Param("afterRetryAt") LocalDateTime afterRetryAt,
                @Param("afterId") long afterId,
                @Param("limit") int limit);

        @Select(
                """
                SELECT * FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND source_operation_no=#{operationNo} AND source_no=#{sourceNo}
                ORDER BY execution_no
                """)
        List<BtyServiceExecutionFence> findSourceCoordinates(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("operationNo") String operationNo,
                @Param("sourceNo") String sourceNo);

        @Select(
                """
                SELECT * FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND execution_no=#{executionNo} FOR UPDATE
                """)
        BtyServiceExecutionFence lockOriginal(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("executionNo") String executionNo);

        @Select(
                """
                SELECT * FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND task_no=#{taskNo}
                """)
        BtyServiceExecutionFence findTask(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("taskNo") String taskNo);

        @Select(
                """
                SELECT * FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'
                  AND source_line_no=#{sourceLineNo} ORDER BY unit_ordinal
                """)
        List<BtyServiceExecutionFence> allLineHistory(@Param("sourceLineNo") String sourceLineNo);

        @Select(
                """
                SELECT COUNT(*) FROM bty_service_execution_fence WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{entityNo}
                  AND store_no=#{storeNo} AND work_order_no=#{workOrderNo}
                  AND intent_state IN ('FROZEN','${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_PENDING}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@PREPARED_OBSERVED}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@SUSPEND_REQUESTED}')
                """)
        int activeForWorkOrder(
                @Param("entityNo") String entityNo,
                @Param("storeNo") String storeNo,
                @Param("workOrderNo") String workOrderNo);

        @Update(
                """
                UPDATE bty_service_execution_fence SET intent_state='${@ai.neargo.shop.beauty.entity.BtyServiceTask@SUSPEND_REQUESTED}',
                  source_fence_revision=source_fence_revision+1,version=version+1,
                  suspension_intent_revision=#{row.suspensionIntentRevision},
                  suspension_manual_epoch=#{row.suspensionManualEpoch},
                  suspension_observation_version=#{row.suspensionObservationVersion},
                  suspension_observed_revision=#{row.suspensionObservedRevision},
                  suspension_observed_hash=#{row.suspensionObservedHash},suspension_reason=#{row.suspensionReason},
                  suspension_proof_hash=#{row.suspensionProofHash},next_retry_at=#{row.nextRetryAt},
                  updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
                  AND fence_no=#{row.fenceNo} AND execution_no=#{row.executionNo}
                  AND binding_hash=#{row.bindingHash} AND payload_hash=#{row.payloadHash}
                  AND source_intent_hash=#{row.sourceIntentHash} AND version=#{expectedVersion}
                  AND source_fence_revision=#{expectedIntentRevision} AND suspension_intent_revision IS NULL
                  AND intent_state IN ('FROZEN','${@ai.neargo.shop.beauty.entity.BtyServiceTask@EXECUTION_PENDING}','${@ai.neargo.shop.beauty.entity.BtyServiceTask@PREPARED_OBSERVED}') AND deleted=0
                """)
        int suspendOriginal(
                @Param("row") BtyServiceExecutionFence row,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedIntentRevision") long expectedIntentRevision);

        @Update(
                """
                UPDATE bty_service_execution_fence SET observation_epoch=observation_epoch+1,version=version+1,
                  next_retry_at=#{retryAt},updated_at=#{now},updated_by=#{actor}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
                  AND execution_no=#{row.executionNo} AND binding_hash=#{row.bindingHash}
                  AND source_intent_hash=#{row.sourceIntentHash} AND payload_hash=#{row.payloadHash}
                  AND source_fence_revision=#{row.sourceFenceRevision} AND version=#{row.version}
                  AND observation_epoch=#{row.observationEpoch} AND deleted=0
                """)
        int claimExecutionObservation(
                @Param("row") BtyServiceExecutionFence row,
                @Param("retryAt") LocalDateTime retryAt,
                @Param("now") LocalDateTime now,
                @Param("actor") String actor);

        @Update(
                """
                UPDATE bty_service_execution_fence SET observed_grant_no=#{row.observedGrantNo},
                  observed_grant_revision=#{row.observedGrantRevision},observed_grant_state=#{row.observedGrantState},
                  intent_state=#{row.intentState},next_retry_at=#{row.nextRetryAt},version=version+1,
                  updated_at=#{row.updatedAt},updated_by=#{row.updatedBy}
                WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
                  AND execution_no=#{row.executionNo} AND binding_hash=#{row.bindingHash}
                  AND source_intent_hash=#{row.sourceIntentHash} AND payload_hash=#{row.payloadHash}
                  AND version=#{expectedVersion} AND source_fence_revision=#{expectedIntentRevision}
                  AND observation_epoch=#{expectedEpoch} AND deleted=0
                """)
        int applyExecutionObservation(
                @Param("row") BtyServiceExecutionFence row,
                @Param("expectedVersion") long expectedVersion,
                @Param("expectedIntentRevision") long expectedIntentRevision,
                @Param("expectedEpoch") long expectedEpoch);
    }

    /** Companion originals never replace the permanent task/fence/unit ownership relation. */
    @Mapper
    public interface ServiceExecutionStockIntentMapper
            extends IndustryTableMapper<BtyServiceExecutionStockIntent> {
        @Select(
                """
                SELECT * FROM bty_service_execution_stock_intent WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'
                  AND entity_no=#{entity} AND store_no=#{store} AND execution_no=#{execution} AND deleted=0
                """)
        BtyServiceExecutionStockIntent find(
                @Param("entity") String entity,
                @Param("store") String store,
                @Param("execution") String execution);

        @Select(
                """
                SELECT * FROM bty_service_execution_stock_intent WHERE tenant_no='${@ai.neargo.shop.beauty.BeautyTenant@NO}'
                  AND entity_no=#{entity} AND store_no=#{store} AND execution_no=#{execution} AND deleted=0 FOR UPDATE
                """)
        BtyServiceExecutionStockIntent lock(
                @Param("entity") String entity,
                @Param("store") String store,
                @Param("execution") String execution);

        @Update(
                """
                UPDATE bty_service_execution_stock_intent s
                SET route_no=#{row.routeNo},route_hash=#{row.routeHash},evidence_json=#{row.evidenceJson},
                  evidence_hash=#{row.evidenceHash},evidence_observed_at=#{row.evidenceObservedAt},
                  receipt_json=#{row.receiptJson},receipt_hash=#{row.receiptHash},
                  receipt_observed_at=#{row.receiptObservedAt},observation_state=#{row.observationState},
                  pending_reason=#{row.pendingReason},source_fence_revision=#{row.sourceFenceRevision},
                  observation_epoch=observation_epoch+1,version=version+1,updated_at=#{row.updatedAt},
                  updated_by=#{row.updatedBy}
                WHERE id=#{row.id} AND lookup_hash=#{row.lookupHash} AND reference_hash=#{row.referenceHash}
                  AND version=#{version} AND observation_epoch=#{epoch}
                  AND version<9223372036854775806 AND observation_epoch<9223372036854775806
                  AND (route_no IS NULL OR (route_no=#{row.routeNo} AND route_hash=#{row.routeHash}))
                """)
        // 执行围栏在行业库（B-5d）：原来这里 EXISTS 核对围栏的版本与轮次；调用方在行业事务里锁住围栏后再调本方法，
        // 由调用方按锁住的围栏核对（ServiceTaskStockPreparationCoordinator）
        int observe(
                @Param("row") BtyServiceExecutionStockIntent row,
                @Param("version") long version,
                @Param("epoch") long epoch);
    }
}
