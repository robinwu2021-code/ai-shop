package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.service.impl.CheckBusinessGuardServiceImpl;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

public class CheckAmendmentGuardTest {
    private JdbcTemplate db;
    private CheckBusinessGuardServiceImpl guard;

    public static Timestamp utc(Integer ignored) {
        return Timestamp.valueOf(LocalDateTime.of(2026, 10, 25, 0, 0));
    }

    @BeforeEach
    void setup() {
        var ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:guard_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        db = new JdbcTemplate(ds);
        db.execute(
                "CREATE ALIAS UTC_TIMESTAMP FOR"
                    + " 'ai.neargo.shop.food.scenario.CheckAmendmentGuardTest.utc'");
        db.execute(
                "CREATE TABLE fnb_order_batch(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),batch_no VARCHAR(32),check_no VARCHAR(32),deleted INT)");
        db.execute(
                "CREATE TABLE fnb_order_line(tenant_no VARCHAR(32),entity_no VARCHAR(32),batch_no"
                    + " VARCHAR(32),food_line_no VARCHAR(32),deleted INT)");
        PortionTable.create(db);
        db.execute(
                "CREATE TABLE fnb_check_line_membership(store_no VARCHAR(32) DEFAULT 'S',tenant_no VARCHAR(32),"
                    + "entity_no"
                    + " VARCHAR(32),batch_no VARCHAR(32),active_line_no VARCHAR(32),check_no"
                    + " VARCHAR(32),deleted INT)");
        db.execute(
                "CREATE TABLE fnb_check_batch_membership(tenant_no VARCHAR(32),entity_no"
                    + " VARCHAR(32),batch_no VARCHAR(32),check_no VARCHAR(32),deleted"
                    + " INT,detached_at TIMESTAMP)");
        db.execute(
                "CREATE TABLE fnb_return(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),batch_no VARCHAR(32),deleted INT,status VARCHAR(32))");
        db.execute(
                "CREATE TABLE fnb_check(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),check_no VARCHAR(32),deleted INT,status"
                    + " VARCHAR(16),service_state VARCHAR(16))");
        db.execute(
                "CREATE TABLE fnb_check_freeze(entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),active_check_no VARCHAR(32))");
        db.execute(
                "CREATE TABLE fnb_settlement_item(entity_no VARCHAR(32),settlement_no"
                    + " VARCHAR(32),payment_root_no VARCHAR(32),check_no VARCHAR(32),deleted INT)");
        db.execute(
                "CREATE TABLE fnb_settlement(entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),settlement_no VARCHAR(32),status VARCHAR(16),deleted INT)");
        db.execute(
                "CREATE TABLE fnb_core_order_binding(entity_no VARCHAR(32),batch_no"
                    + " VARCHAR(32),payment_root_no VARCHAR(32))");
        db.execute(
                "CREATE TABLE fnb_business_share_plan(entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),active_check_no VARCHAR(32),status"
                    + " VARCHAR(32),cancellation_reason VARCHAR(255),updated_by"
                    + " VARCHAR(32),updated_at TIMESTAMP,version BIGINT)");
        db.update("INSERT INTO fnb_order_batch VALUES('MAIN','E','S','B','OLD',0)");
        db.update("INSERT INTO fnb_order_line VALUES('MAIN','E','B','L',0)");
        db.update("INSERT INTO fnb_check_line_membership VALUES('S','MAIN','E','B','L','NEW',0)");
        db.update(
                "INSERT INTO fnb_check"
                    + " VALUES('MAIN','E','S','OLD',0,'CLOSED','CLOSED'),('MAIN','E','S','NEW',0,'OPEN','OPEN')");
        guard = new CheckBusinessGuardServiceImpl(new FoodBusinessOperationsMapper(ds));
    }

    @Test
    void pendingReturnUsesCurrentPortionAndBatchesGuardQueries() {
        for (int i = 1; i <= 80; i++) {
            db.update("INSERT INTO fnb_order_batch VALUES('MAIN','E','S',?,'OLD',0)", "B" + i);
            db.update("INSERT INTO fnb_order_line VALUES('MAIN','E',?,?,0)", "B" + i, "L" + i);
        }
        db.update("INSERT INTO fnb_order_line_portion(entity_no,store_no,batch_no,food_line_no,portion_no,"
                + "check_no,status) VALUES('E','S','B80','L80','P','NEW','ACTIVE')");
        db.update("INSERT INTO fnb_return VALUES('MAIN','E','S','B80',0,'APPROVAL_UNKNOWN')");
        var mapper = new FoodBusinessOperationsMapper(db.getDataSource());
        db.execute("SET QUERY_STATISTICS TRUE");
        long start = System.nanoTime();
        assertThat(mapper.checkBusinessGuardPendingReturns("E", "S", "OLD")).isZero();
        assertThat(mapper.checkBusinessGuardPendingReturns("E", "S", "NEW")).isOne();
        var reads = db.queryForList("SELECT SQL_STATEMENT FROM INFORMATION_SCHEMA.QUERY_STATISTICS "
                + "WHERE UPPER(SQL_STATEMENT) LIKE 'SELECT %FNB_%'", String.class);
        assertThat(reads).isNotEmpty();
        int count = db.queryForObject("SELECT SUM(EXECUTION_COUNT) FROM INFORMATION_SCHEMA.QUERY_STATISTICS "
                + "WHERE UPPER(SQL_STATEMENT) LIKE 'SELECT %FNB_%' AND SQL_STATEMENT NOT LIKE '%QUERY_STATISTICS%'",
                Integer.class);
        assertThat(count).isLessThanOrEqualTo(10);
        System.out.printf("guard 81 batches %d SQL, %.2f ms%n", count, (System.nanoTime() - start) / 1e6);
        reads.forEach(FoodReadBudget::verifyTables);
    }

    @Test
    void lockedEvidenceKeepsMembershipVersionsOrderAndNullsAfterPortionMoves() {
        db.execute("ALTER TABLE fnb_order_batch ADD (version BIGINT DEFAULT 7, status VARCHAR(32),"
                + " quote_ref VARCHAR(32),quote_hash VARCHAR(32))");
        db.execute("ALTER TABLE fnb_order_line ADD (version BIGINT DEFAULT 8,qty DECIMAL(18,6),unit VARCHAR(16),"
                + "source_line_ref VARCHAR(32),seat_no VARCHAR(32),selection_version BIGINT DEFAULT 9)");
        db.execute("ALTER TABLE fnb_check_batch_membership ADD (membership_no VARCHAR(32),version BIGINT)");
        db.execute("ALTER TABLE fnb_check_line_membership ADD (membership_no VARCHAR(32),version BIGINT)");
        db.update("UPDATE fnb_check_line_membership SET membership_no='LM',version=2");
        db.update("INSERT INTO fnb_check_batch_membership VALUES('MAIN','E','B','OLD',0,NULL,'BM',3)");
        db.update("INSERT INTO fnb_order_line_portion(entity_no,store_no,batch_no,food_line_no,portion_no,"
                + "check_no,status) VALUES('E','S','B','L','P','OLD','ACTIVE')");
        var mapper = new FoodBusinessOperationsMapper(db.getDataSource());
        assertThat(mapper.checkCollaborationSelectOrderLine("E", "S", "NEW")).isEmpty();
        var found = mapper.checkCollaborationSelectOrderLine("E", "S", "OLD");
        assertThat(found).hasSize(1);
        var snapshot = found.getFirst().snapshot();
        assertThat(snapshot.keySet()).containsExactly("food_line_no", "source_line_ref", "batch_no", "qty",
                "unit", "line_version", "seat_no", "selection_version", "status", "batch_version", "quote_ref",
                "quote_hash", "membership_no", "membership_version", "line_membership_no", "line_membership_version");
        assertThat(snapshot).containsEntry("membership_no", "BM").containsEntry("membership_version", 3L)
                .containsEntry("line_membership_no", "LM").containsEntry("line_membership_version", 2L)
                .containsEntry("seat_no", null);
    }

    @Test
    void movedLineUsesCurrentOwnerFreezeAndInvalidatesItsAa() {
        assertThatCode(() -> guard.lockBatchChecks("E", "S", "B")).doesNotThrowAnyException();
        db.update("INSERT INTO fnb_check_freeze VALUES('E','S','NEW')");
        assertThatThrownBy(() -> guard.lockBatchChecks("E", "S", "B"))
                .isInstanceOf(BizException.class);
        db.update("DELETE FROM fnb_check_freeze");
        db.update(
                "INSERT INTO fnb_business_share_plan"
                    + " VALUES('E','S','NEW','CONFIRMED_BUSINESS_ONLY',NULL,NULL,NULL,0)");
        guard.invalidateBatchShares("E", "S", "B", "A", "RETURN_REQUEST");
        assertThat(db.queryForObject("SELECT status FROM fnb_business_share_plan", String.class))
                .isEqualTo("CANCELLED_BUSINESS_ONLY");
    }

    /** 一批拆到两桌：一桌已经关了，只挡退那桌的菜 */
    @Test
    void aClosedTableBlocksOnlyItsOwnDishes() {
        db.update("INSERT INTO fnb_order_line VALUES('MAIN','E','B','L2',0)");
        assertThatThrownBy(() -> guard.lockBatchChecks("E", "S", "B")).isInstanceOf(BizException.class);
        assertThatCode(() -> guard.lockDishChecks("E", "S", "B", List.of("L"), List.of())).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.lockDishChecks("E", "S", "B", List.of("L", "L2"), List.of()))
                .isInstanceOf(BizException.class);
    }

    /** 一道菜按份拆到两桌：退哪一份只看那份在的桌 */
    @Test
    void aClosedTableDoesNotBlockAPortionOnAnotherTable() {
        db.update("INSERT INTO fnb_order_line_portion(entity_no,batch_no,food_line_no,portion_no,check_no,status)"
                + " VALUES('E','B','L','P1','OLD','ACTIVE'),('E','B','L','P2','NEW','ACTIVE'),"
                + "('E','B','L','P0','NEW','REPLACED')");
        assertThatCode(() -> guard.lockDishChecks("E", "S", "B", List.of("L"), List.of("P2")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.lockDishChecks("E", "S", "B", List.of("L"), List.of("P1")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> guard.lockDishChecks("E", "S", "B", List.of("L"), List.of()))
                .isInstanceOf(BizException.class);
    }

    @Test
    void pendingAmendmentBlocksOnlyCurrentOwnerFreezeUntilConfirmed() {
        for (String status :
                new String[] {"BUSINESS_REQUESTED", "APPROVAL_PENDING", "APPROVAL_UNKNOWN"}) {
            db.update("DELETE FROM fnb_return");
            db.update("INSERT INTO fnb_return VALUES('MAIN','E','S','B',0,?)", status);
            assertThatThrownBy(() -> guard.assertNoPendingChanges("E", "S", "NEW"))
                    .isInstanceOf(BizException.class);
            assertThatCode(() -> guard.assertNoPendingChanges("E", "S", "OLD"))
                    .doesNotThrowAnyException();
        }
        db.update("UPDATE fnb_return SET status='APPROVED'");
        assertThatCode(() -> guard.assertNoPendingChanges("E", "S", "NEW"))
                .doesNotThrowAnyException();
    }
}
