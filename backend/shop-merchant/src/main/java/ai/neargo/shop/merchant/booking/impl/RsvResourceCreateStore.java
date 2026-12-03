package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.booking.entity.MchPersonnelSkill;
import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.booking.entity.MchScheduleRule;
import ai.neargo.shop.merchant.dto.ScheduleRuleFactRow;
import ai.neargo.shop.merchant.booking.policy.ScheduleWindowAssembler;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import ai.neargo.shop.merchant.entity.MchPersonnelStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Resource creation on the same connection as the existing primary idempotency mapper. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-create.enabled", havingValue = "true")
public class RsvResourceCreateStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final String trade;

    public RsvResourceCreateStore(@Qualifier("dataSource") DataSource primary,
                                  @Qualifier("transactionManager") PlatformTransactionManager manager,
                                  @Value("${shop.booking.rsv-read.trade-schema}") String tradeSchema) {
        if (!tradeSchema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid reservation schema");
        }
        jdbc = new JdbcTemplate(primary);
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        trade = "`" + tradeSchema + "`.";
    }

    <T> T write(Supplier<T> action) {
        return transaction.execute(status -> action.get());
    }

    /** Staff, qualifications and receipts must use the same bound platform connection. */
    public int insert(MchResource row) {
        requireTransaction();
        return jdbc.update("""
                INSERT INTO %s
                    (tenant_no,entity_no,resource_no,store_no,resource_type,personnel_no,name,capacity,status,
                     version,deleted,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,0,?,?)
                """.formatted(trade + "rsv_resource"), row.getTenantNo(), row.getEntityNo(), row.getResourceNo(),
                row.getStoreNo(), row.getResourceType(), row.getPersonnelNo(), row.getName(), row.getCapacity(),
                row.getStatus(), row.getVersion(), row.getCreatedBy(), row.getUpdatedBy());
    }

    MchResource lockPhysical(String entity, String store, String resource) {
        requireTransaction();
        return jdbc.query("""
                SELECT * FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND store_no=? AND resource_no=?
                  AND deleted=0 FOR UPDATE
                """.formatted(trade + "rsv_resource"), this::resource, entity, store, resource)
                .stream().findFirst().orElse(null);
    }

    /** The personnel row is locked by the caller before looking up the canonical resource. */
    public MchResource lockStaff(String entity, String personnel) {
        requireTransaction();
        return jdbc.query("""
                SELECT * FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND personnel_no=?
                  AND deleted=0 FOR UPDATE
                """.formatted(trade + "rsv_resource"), this::resource, entity, personnel)
                .stream().findFirst().orElse(null);
    }

    /** Reject unsettled booking units, occupancy, cleaning, and capacity changes with existing buckets. */
    public void requireNoWork(MchResource row, boolean capacityChange) {
        requireTransaction();
        requireNoPendingCommands(row.getEntityNo());
        var units = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=?
                  AND deleted=0 AND released_at IS NULL AND (status IS NULL OR status NOT IN ('RELEASED','CONSUMED'))
                """.formatted(trade + "rsv_booking_unit"), Long.class, row.getEntityNo(), row.getResourceNo());
        var segments = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=? AND deleted=0
                  AND (actual_end_at IS NULL OR (cleaning_from IS NOT NULL AND cleaning_completed_at IS NULL))
                """.formatted(trade + "rsv_booking_segment"), Long.class, row.getEntityNo(), row.getResourceNo());
        var buckets = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=?
                  AND (? OR (deleted=0 AND (COALESCE(held_qty,0)<>0 OR COALESCE(confirmed_qty,0)<>0
                    OR COALESCE(occupied_qty,0)<>0 OR COALESCE(cleaning_qty,0)<>0)))
                """.formatted(trade + "rsv_resource_bucket"), Long.class, row.getEntityNo(), row.getResourceNo(),
                capacityChange);
        if (row.getOpenOccupationNo() != null || units != 0 || segments != 0 || buckets != 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /**
     * Schedule edits only reshape working windows; they never move or release bookings. Actual use
     * (open occupation, unfinished segments or cleaning, future occupied/cleaning counters) still fences.
     * Booking units are judged by {@link #futureBookingUnits} against the new windows instead.
     */
    public void requireNoScheduleWork(MchResource row, LocalDateTime now) {
        requireTransaction();
        requireNoPendingCommands(row.getEntityNo());
        var segments = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=? AND deleted=0
                  AND (actual_end_at IS NULL OR (cleaning_from IS NOT NULL AND cleaning_completed_at IS NULL))
                """.formatted(trade + "rsv_booking_segment"), Long.class, row.getEntityNo(), row.getResourceNo());
        var buckets = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=? AND deleted=0
                  AND (end_at IS NULL OR end_at>?)
                  AND (COALESCE(occupied_qty,0)<>0 OR COALESCE(cleaning_qty,0)<>0)
                """.formatted(trade + "rsv_resource_bucket"), Long.class, row.getEntityNo(), row.getResourceNo(),
                now);
        if (row.getOpenOccupationNo() != null || segments != 0 || buckets != 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** One unsettled booking slot of a resource in a store; times are UTC. */
    public record BookedUnit(String holdNo, LocalDateTime startAt, LocalDateTime endAt) {}

    /**
     * Unsettled booking units of this store that have not ended yet. Ended ones (no-shows never
     * released, visits never settled) no longer constrain a schedule edit.
     */
    public List<BookedUnit> futureBookingUnits(MchResource row, String store, LocalDateTime now) {
        requireTransaction();
        var units = jdbc.query("""
                SELECT hold_no,start_at,end_at FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=?
                  AND store_no=? AND deleted=0 AND released_at IS NULL
                  AND (status IS NULL OR status NOT IN ('RELEASED','CONSUMED')) AND (end_at IS NULL OR end_at>?)
                ORDER BY start_at LIMIT 10001
                """.formatted(trade + "rsv_booking_unit"), (rs, index) -> new BookedUnit(rs.getString("hold_no"),
                rs.getObject("start_at", LocalDateTime.class), rs.getObject("end_at", LocalDateTime.class)),
                row.getEntityNo(), row.getResourceNo(), store, now);
        if (units.size() > 10000) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return units;
    }

    /** Do not race the recovery of accepted appointment resource commands in the entity. */
    public void requireNoPendingCommands(String entity) {
        requireTransaction();
        var pending = jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND deleted=0
                  AND status IN ('SENT','BOUND','PERMITTED')
                """.formatted(trade + "ord_appointment_command"), Long.class, entity);
        if (pending != 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    int updatePhysical(MchResource row, long revision, String name, int capacity, String status, String actor) {
        requireTransaction();
        return jdbc.update("""
                UPDATE %s SET name=?,capacity=?,status=?,version=version+1,updated_by=?,updated_at=?
                WHERE tenant_no='MAIN' AND entity_no=? AND store_no=? AND resource_no=?
                  AND resource_type IN ('ROOM','SEAT','DEVICE') AND personnel_no IS NULL
                  AND deleted=0 AND version=? AND version<9223372036854775807
                """.formatted(trade + "rsv_resource"), name, capacity, status, actor, now(), row.getEntityNo(),
                row.getStoreNo(), row.getResourceNo(), revision);
    }

    /** Personnel status uses the same locked canonical resource and scope as employment. */
    public int updateStaffStatus(MchResource resource, String actor) {
        requireTransaction();
        return jdbc.update("""
                UPDATE %s SET status=?,version=version+1,updated_by=?,updated_at=?
                WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=? AND resource_type='STAFF'
                  AND personnel_no=? AND store_no IS NULL AND deleted=0 AND version=?
                  AND version<9223372036854775807
                """.formatted(trade + "rsv_resource"), resource.getStatus(), actor, now(), resource.getEntityNo(),
                resource.getResourceNo(), resource.getPersonnelNo(), resource.getVersion());
    }

    /** An effective store schedule must be resolved before changing staff qualifications. */
    public long countStoreScheduleRules(String entity, String store, String resource) {
        requireTransaction();
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND store_no=?
                  AND resource_no=? AND deleted=0 AND status='ACTIVE'
                """.formatted(trade + "rsv_schedule_rule"), Long.class, entity, store, resource);
    }

    MchResource lockScheduleResource(String entity, String store, String no) {
        requireTransaction();
        return jdbc.query("""
                SELECT * FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=?
                  AND (resource_type='STAFF' OR store_no=?) AND deleted=0 FOR UPDATE
                """.formatted(trade + "rsv_resource"), this::resource, entity, no, store)
                .stream().findFirst().orElse(null);
    }

    int advanceRevision(String entity, String resource, long expected, String actor) {
        requireTransaction();
        return jdbc.update("""
                UPDATE %s SET version=version+1,updated_by=?,updated_at=?
                WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=? AND deleted=0
                  AND version=? AND version<9223372036854775807
                """.formatted(trade + "rsv_resource"), actor, now(), entity, resource, expected);
    }

    int retireWeeklyRule(String entity, String store, String resource, String rule, String reason, String actor) {
        requireTransaction();
        return jdbc.update("""
                UPDATE %s SET status='INACTIVE',reason=?,updated_by=?,updated_at=?,version=version+1
                WHERE tenant_no='MAIN' AND entity_no=? AND store_no=? AND resource_no=? AND rule_no=?
                  AND local_date IS NULL AND weekday_mask IS NOT NULL AND deleted=0 AND status='ACTIVE'
                """.formatted(trade + "rsv_schedule_rule"), reason, actor, now(), entity, store, resource, rule);
    }

    int insertWeeklyRule(MchScheduleRule rule, String reason) {
        requireTransaction();
        return jdbc.update("""
                INSERT INTO %s (tenant_no,entity_no,store_no,resource_no,rule_no,rule_type,timezone,
                  weekday_mask,start_minute,end_minute,end_day_offset,valid_from,valid_to,status,reason,
                  deleted,version,created_by,updated_by)
                VALUES ('MAIN',?,?,?,?,'WEEKLY',?,?,?,?,?,?,?,'ACTIVE',?,0,1,?,?)
                """.formatted(trade + "rsv_schedule_rule"), rule.getEntityNo(), rule.getStoreNo(),
                rule.getResourceNo(), rule.getRuleNo(), rule.getTimezone(), rule.getWeekdayMask(),
                rule.getStartMinute(), rule.getEndMinute(), rule.getEndDayOffset(), rule.getValidFrom(),
                rule.getValidTo(), reason, rule.getCreatedBy(), rule.getUpdatedBy());
    }

    long countActiveWeeklyRules(String entity, String resource) {
        requireTransaction();
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM %s WHERE tenant_no='MAIN' AND entity_no=? AND resource_no=?
                  AND local_date IS NULL AND weekday_mask IS NOT NULL AND deleted=0 AND status='ACTIVE'
                """.formatted(trade + "rsv_schedule_rule"), Long.class, entity, resource);
    }

    List<ScheduleWindowsPort.Window> currentWindows(ScheduleWindowsPort.Query query, String resource) {
        requireTransaction();
        var from = LocalDateTime.ofInstant(query.startAt(), ZoneOffset.UTC);
        var until = LocalDateTime.ofInstant(query.endAt(), ZoneOffset.UTC);
        var facts = jdbc.query("""
                SELECT w.rule_no,r.resource_no,s.store_no,q.store_no AS requested_store_no,w.timezone,
                  w.weekday_mask,w.start_minute,w.end_minute,w.end_day_offset,w.valid_from,w.valid_to,
                  (r.resource_type='STAFF') AS staff,a.assignment_no,
                  a.valid_from AS employment_from,a.valid_to AS employment_to
                FROM %1$srsv_schedule_rule w
                JOIN %1$srsv_resource r ON r.tenant_no=w.tenant_no AND r.entity_no=w.entity_no
                  AND r.resource_no=w.resource_no
                JOIN mch_entity e ON e.tenant_no=r.tenant_no AND e.entity_no=r.entity_no
                JOIN mch_store s ON s.tenant_no=w.tenant_no AND s.entity_no=w.entity_no AND s.store_no=w.store_no
                JOIN mch_store q ON q.tenant_no=r.tenant_no AND q.entity_no=r.entity_no AND q.store_no=?
                LEFT JOIN mch_personnel p ON r.resource_type='STAFF' AND p.tenant_no=r.tenant_no
                  AND p.entity_no=r.entity_no AND p.personnel_no=r.personnel_no AND p.deleted=0 AND p.status='ACTIVE'
                LEFT JOIN mch_personnel_store a ON a.tenant_no=p.tenant_no AND a.entity_no=p.entity_no
                  AND a.personnel_no=p.personnel_no AND a.store_no=s.store_no AND a.deleted=0
                  AND a.status='ACTIVE' AND a.valid_from<? AND (a.valid_to IS NULL OR a.valid_to>?)
                WHERE w.tenant_no=? AND w.entity_no=? AND r.resource_no=? AND w.deleted=0 AND w.status='ACTIVE'
                  AND w.local_date IS NULL AND w.weekday_mask IS NOT NULL
                  AND r.deleted=0 AND r.status='ACTIVE' AND e.deleted=0 AND e.status='ACTIVE' AND e.archived_at IS NULL
                  AND s.deleted=0 AND s.accepting_orders=1 AND q.deleted=0 AND q.status='ACTIVE'
                  AND ((r.resource_type='STAFF' AND a.assignment_no IS NOT NULL)
                    OR (r.resource_type IN ('ROOM','SEAT','DEVICE') AND r.store_no=s.store_no AND s.store_no=q.store_no))
                  AND w.valid_from<=? AND (w.valid_to IS NULL OR w.valid_to>=?)
                ORDER BY r.resource_no,w.rule_no,a.assignment_no LIMIT 2001
                """.formatted(trade), (rs, index) -> new ScheduleRuleFactRow(rs.getString("rule_no"),
                rs.getString("resource_no"), rs.getString("store_no"), rs.getString("requested_store_no"),
                rs.getString("timezone"), rs.getInt("weekday_mask"), rs.getInt("start_minute"),
                rs.getInt("end_minute"), rs.getInt("end_day_offset"), rs.getObject("valid_from", LocalDate.class),
                rs.getObject("valid_to", LocalDate.class), rs.getBoolean("staff"), rs.getString("assignment_no"),
                rs.getObject("employment_from", LocalDateTime.class), rs.getObject("employment_to", LocalDateTime.class)),
                query.storeNo(), until, from, query.tenantNo(), query.entityNo(), resource,
                until.toLocalDate().plusDays(2), from.toLocalDate().minusDays(2));
        if (facts.size() > 2000) {
            throw new IllegalStateException("too many schedule employment rows");
        }
        return ScheduleWindowAssembler.expand(facts, query);
    }

    /** Revoke the verified qualifications belonging to the superseded assignment window. */
    public void revokeSkills(MchPersonnelStore assignment, String actor) {
        requireTransaction();
        var end = assignment.getValidTo();
        jdbc.update("""
                UPDATE %s SET status='REVOKED',updated_at=?,updated_by=?,version=version+1
                WHERE tenant_no='MAIN' AND entity_no=? AND personnel_no=? AND store_no=?
                  AND status='VERIFIED' AND deleted=0 AND valid_from=?
                  AND (valid_to=? OR (valid_to IS NULL AND ? IS NULL))
                """.formatted(trade + "rsv_personnel_skill"), now(), actor, assignment.getEntityNo(),
                assignment.getPersonnelNo(), assignment.getStoreNo(), assignment.getValidFrom(), end, end);
    }

    /** The qualification is valid only with the personnel assignment written by the same transaction. */
    public int insertSkill(MchPersonnelSkill skill) {
        requireTransaction();
        return jdbc.update("""
                INSERT INTO %s
                    (tenant_no,entity_no,skill_no,personnel_no,store_no,goods_no,sku_no,level_code,
                     valid_from,valid_to,status,verified_by,deleted,version,created_by,updated_by)
                VALUES ('MAIN',?,?,?,?,?,?,?,?,?,?,?,0,1,?,?)
                """.formatted(trade + "rsv_personnel_skill"), skill.getEntityNo(), skill.getSkillNo(),
                skill.getPersonnelNo(), skill.getStoreNo(), skill.getGoodsNo(), skill.getSkuNo(), skill.getLevelCode(),
                skill.getValidFrom(), skill.getValidTo(), skill.getStatus(), skill.getVerifiedBy(),
                skill.getVerifiedBy(), skill.getVerifiedBy());
    }

    /** Reads the uncommitted qualifications for the personnel response using the writer's connection. */
    public List<MchPersonnelSkill> currentSkills(String entity, String store, String personnel) {
        requireTransaction();
        return jdbc.query("""
                SELECT skill_no,goods_no,sku_no,level_code,valid_from,valid_to,status FROM %s
                WHERE tenant_no='MAIN' AND entity_no=? AND store_no=? AND personnel_no=? AND deleted=0
                  AND status='VERIFIED' AND (valid_to IS NULL OR valid_to>?) ORDER BY skill_no LIMIT 201
                """.formatted(trade + "rsv_personnel_skill"), (rs, index) -> {
                    var skill = new MchPersonnelSkill();
                    skill.setSkillNo(rs.getString("skill_no"));
                    skill.setGoodsNo(rs.getString("goods_no"));
                    skill.setSkuNo(rs.getString("sku_no"));
                    skill.setLevelCode(rs.getString("level_code"));
                    skill.setValidFrom(rs.getObject("valid_from", LocalDateTime.class));
                    skill.setValidTo(rs.getObject("valid_to", LocalDateTime.class));
                    skill.setStatus(rs.getString("status"));
                    return skill;
                }, entity, store, personnel, now());
    }

    private MchResource resource(ResultSet rs, int index) throws SQLException {
        var row = new MchResource();
        row.setTenantNo(rs.getString("tenant_no"));
        row.setEntityNo(rs.getString("entity_no"));
        row.setResourceNo(rs.getString("resource_no"));
        row.setStoreNo(rs.getString("store_no"));
        row.setResourceType(rs.getString("resource_type"));
        row.setPersonnelNo(rs.getString("personnel_no"));
        row.setName(rs.getString("name"));
        row.setCapacity(rs.getInt("capacity"));
        row.setStatus(rs.getString("status"));
        row.setVersion(rs.getLong("version"));
        row.setOpenOccupationNo(rs.getString("open_occupation_no"));
        return row;
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(jdbc.getDataSource())) {
            throw new IllegalStateException("Reservation write requires the platform transaction");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
