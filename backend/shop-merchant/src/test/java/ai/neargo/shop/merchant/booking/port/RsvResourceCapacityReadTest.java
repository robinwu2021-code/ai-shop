package ai.neargo.shop.merchant.booking.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Target;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort.Replacement;
import ai.neargo.shop.spi.resource.ResourceFactsPort;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Binding;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RsvResourceCapacityReadTest {
    private static final LocalDateTime START = LocalDateTime.parse("2026-12-01T02:00:00");
    private static final ResourceFactsPort.ResourceFact STAFF =
            new ResourceFactsPort.ResourceFact("R", ResourceFactsPort.Type.STAFF, null, "P", "Staff", 6, false);
    private JdbcTemplate jdbc;
    private RsvResourceCapacityRead reads;

    @BeforeEach
    void createSchema() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:rsv_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE rsv_booking (tenant_no VARCHAR, entity_no VARCHAR, hold_no VARCHAR,
                  store_no VARCHAR, status VARCHAR, expires_at TIMESTAMP, deleted INT,
                  source_type VARCHAR, source_no VARCHAR, version BIGINT, is_current INT, execution_started_at TIMESTAMP)
                """);
        jdbc.execute("""
                CREATE TABLE rsv_booking_unit (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                  resource_no VARCHAR, bucket_no VARCHAR, hold_no VARCHAR, start_at TIMESTAMP, end_at TIMESTAMP,
                  qty INT, status VARCHAR, released_at TIMESTAMP, consumed_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE rsv_resource_bucket (tenant_no VARCHAR, entity_no VARCHAR, resource_no VARCHAR,
                  bucket_no VARCHAR, start_at TIMESTAMP, end_at TIMESTAMP, capacity INT, held_qty INT,
                  confirmed_qty INT, occupied_qty INT, cleaning_qty INT, status VARCHAR, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE rsv_booking_segment (tenant_no VARCHAR, entity_no VARCHAR, resource_no VARCHAR,
                  occupation_no VARCHAR, actual_start_at TIMESTAMP, actual_end_at TIMESTAMP, cleaning_from TIMESTAMP,
                  cleaning_completed_at TIMESTAMP, qty INT, deleted INT)
                """);
        reads = new RsvResourceCapacityRead(source, new DataSourceTransactionManager(source));
    }

    @Test
    void heldAndConfirmedFromAnotherStoreAndLiveSegmentsShareStaffCapacity() {
        booking("H", "HELD");
        booking("C", "CONFIRMED");
        booking("U", "IN_USE");
        booking("F", "FINISHED");
        unit("H", "HELD");
        unit("C", "CONFIRMED");
        bucket(1, 1, 1, 1, "OPEN");
        jdbc.update("INSERT INTO rsv_booking_segment VALUES ('MAIN','E','R','U',?,NULL,NULL,NULL,1,0)",
                START.minusHours(2));
        jdbc.update("INSERT INTO rsv_booking_segment VALUES ('MAIN','E','R','F',?,?,?,NULL,1,0)",
                START.minusHours(2), START.minusHours(1), START.minusHours(1));
        assertEquals(4, used());
        assertEquals(2L, reads.actualUsed("MAIN", "E", List.of("R"), START).get("R"));
    }

    @Test
    void unresolvedCleaningDoesNotBecomeFreeWhenNoBucketWasProjected() {
        booking("F", "FINISHED");
        jdbc.update("INSERT INTO rsv_booking_segment VALUES ('MAIN','E','R','F',?,?,?,NULL,2,0)",
                START.minusHours(2), START.minusHours(1), START.minusHours(1));
        assertEquals(2, used());
        jdbc.update("UPDATE rsv_booking_segment SET cleaning_completed_at=?", START);
        assertEquals(0, used());
    }

    @Test
    void partialWindowCoversWholeBucketWithoutDoubleCountingSameSegment() {
        booking("F", "FINISHED");
        jdbc.update("INSERT INTO rsv_booking_segment VALUES ('MAIN','E','R','F',?,?,?,NULL,2,0)",
                START.plusMinutes(2), START.plusMinutes(3), START.plusMinutes(3));
        bucket(0, 0, 2, 2, "OPEN");
        var capacity = reads.capacity("MAIN", "E", List.of(STAFF), START.toInstant(ZoneOffset.UTC),
                START.plusMinutes(1).toInstant(ZoneOffset.UTC)).getFirst();
        assertEquals(2, capacity.used());
        assertEquals(START.plusMinutes(5).toInstant(ZoneOffset.UTC), capacity.to());
    }

    @Test
    void orphanedUnitsAndUnexplainedCountersFailClosed() {
        unit("missing", "HELD");
        assertThrows(BizException.class, this::used);
        jdbc.update("DELETE FROM rsv_booking_unit");
        bucket(0, 0, 1, 0, "OPEN");
        assertThrows(BizException.class, this::used);
    }

    @Test
    void inactiveUnitWithoutItsTerminalEvidenceDoesNotFreeCapacity() {
        booking("H", "RELEASED");
        unit("H", "RELEASED");
        bucket(0, 0, 0, 0, "OPEN");
        assertThrows(BizException.class, this::used);
        jdbc.update("UPDATE rsv_booking_unit SET released_at=?", START);
        assertEquals(0, used());
    }

    @Test
    void closedBucketDoesNotAdvertiseCapacity() {
        bucket(0, 0, 0, 0, "CLOSED");
        assertEquals(6, used());
    }

    @Test
    void replacementCreditsOnlyItsOwnCurrentConfirmationAndCannotReopenAClosedBucket() {
        booking("OWN", "CONFIRMED");
        booking("OTHER_HOLD", "CONFIRMED");
        unit("OWN", "CONFIRMED");
        unit("OTHER_HOLD", "CONFIRMED");
        bucket(0, 2, 0, 0, "OPEN");
        var binding = new Binding("MAIN", "E", "OTHER", "CMD", "APPOINTMENT", "OWN", 2, "CONFIRM",
                "a".repeat(64), "b".repeat(64));
        var proof = new Replacement(binding, new Target("OWN", 2, 1));
        assertEquals(2, used());
        assertEquals(1, used(proof));
        jdbc.update("UPDATE rsv_resource_bucket SET status='CLOSED'");
        assertEquals(6, used(proof));
        jdbc.update("UPDATE rsv_booking SET is_current=0 WHERE hold_no='OWN'");
        assertThrows(BizException.class, () -> used(proof));
    }

    private void booking(String hold, String status) {
        jdbc.update("INSERT INTO rsv_booking VALUES ('MAIN','E',?,'OTHER',?,?,0,'APPOINTMENT',?,2,1,NULL)",
                hold, status, START.minusHours(1), hold);
    }

    private void unit(String hold, String status) {
        jdbc.update("INSERT INTO rsv_booking_unit VALUES ('MAIN','E','OTHER','R','B',?,?,?,1,?,NULL,NULL,0)",
                hold, START, START.plusMinutes(5), status);
    }

    private void bucket(int held, int confirmed, int occupied, int cleaning, String status) {
        jdbc.update("INSERT INTO rsv_resource_bucket VALUES ('MAIN','E','R','B',?,?,6,?,?,?,?,?,0)",
                START, START.plusMinutes(5), held, confirmed, occupied, cleaning, status);
    }

    private int used() {
        return used(null);
    }

    private int used(Replacement replacement) {
        return reads.capacity("MAIN", "E", List.of(STAFF), START.toInstant(ZoneOffset.UTC),
                START.plusMinutes(5).toInstant(ZoneOffset.UTC), replacement).getFirst().used();
    }
}
