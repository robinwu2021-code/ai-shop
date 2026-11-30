package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.booking.entity.MchPersonnelSkill;
import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.entity.MchPersonnelStore;
import java.sql.ResultSet;
import java.sql.SQLException;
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
