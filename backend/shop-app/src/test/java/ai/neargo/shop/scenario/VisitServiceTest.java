package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.VisitPort;
import ai.neargo.shop.spi.trade.VisitPort.AttendeeInput;
import ai.neargo.shop.spi.trade.VisitPort.Header;
import ai.neargo.shop.spi.trade.VisitPort.LineRef;
import ai.neargo.shop.spi.trade.VisitPort.Open;
import ai.neargo.shop.spi.trade.VisitPort.Ref;
import ai.neargo.shop.spi.trade.VisitPort.Scope;
import ai.neargo.shop.spi.trade.VisitPort.Visit;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** T6 到店单（TDD-主干挂接端口 §2.4）：跑在按设计结构单独建的交易库上；每个操作正向、非法迁移、重放各一条。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
@DisplayName("交易 · 到店单 VisitPort")
class VisitServiceTest {
    @Autowired VisitPort port;
    @Autowired JdbcTemplate main;
    @Value("${shop.test.trade-db.schema}") String trade;

    final Scope scope = new Scope("MAIN", "E" + uid(8), "S" + uid(8));

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "交易库单独建只在 SHOP_TEST_DB=mysql 时可用");
    }

    @Test
    void openIsReplayableByKeyAndRejectsADifferentRequestUnderTheSameKey() {
        Visit v = open("k1", "T1", 2);
        assertThat(v.status()).isEqualTo(VisitPort.OPEN);
        assertThat(v.serviceState()).isEqualTo(VisitPort.OPEN);
        assertThat(v.checkNo()).startsWith("CK").hasSize(32);
        assertThat(open("k1", "T1", 2).checkNo()).isEqualTo(v.checkNo());
        assertConflict(() -> open("k1", "T2", 2));
    }

    @Test
    void attachLinesReplaysByOperationAndIsFencedByVersionAndFreeze() {
        Visit v = open("k", "T1", 2);
        List<LineRef> two = List.of(line("SO1", "L1", "1"), line("SO1", "L2", "2"));
        Visit a = port.attachLines(ref(v), "OP1", two);
        assertThat(a.lines()).hasSize(2);
        assertThat(a.version()).isEqualTo(v.version() + 1);
        Visit replay = port.attachLines(ref(v), "OP1", two);
        assertThat(replay.version()).isEqualTo(a.version());
        assertConflict(() -> port.attachLines(ref(a), "OP1", List.of(line("SO1", "L1", "3"))));
        assertConflict(() -> port.attachLines(ref(v), "OP2", List.of(line("SO2", "L1", "1"))));
        assertConflict(() -> port.attachLines(ref(a), "OP3", List.of(line("SO1", "L1", "1"))));
        Visit frozen = port.freeze(ref(a), "checking");
        assertThat(frozen.status()).isEqualTo(VisitPort.FROZEN);
        assertConflict(() -> port.attachLines(ref(frozen), "OP4", List.of(line("SO2", "L1", "1"))));
        assertConflict(() -> port.touch(ref(frozen)));
        Visit back = port.unfreeze(ref(frozen));
        assertThat(back.status()).isEqualTo(VisitPort.OPEN);
        assertThat(back.freezeReason()).isNull();
        assertConflict(() -> port.unfreeze(ref(back)));
    }

    @Test
    void moveLinesCanMovePartOfALineAndReplays() {
        Visit s = port.attachLines(ref(open("s", "T1", 2)), "OP1", List.of(line("SO1", "L1", "3")));
        Visit t = open("t", "T2", 2);
        var moved = port.moveLines(ref(s), ref(t), "MV1", List.of(line("SO1", "L1", "1")));
        assertThat(moved.target().lines()).singleElement().satisfies(l -> assertThat(l.qty()).isEqualByComparingTo("1"));
        assertThat(moved.source().lines()).singleElement().satisfies(l -> assertThat(l.qty()).isEqualByComparingTo("2"));
        var again = port.moveLines(ref(s), ref(t), "MV1", List.of(line("SO1", "L1", "1")));
        assertThat(again.target().version()).isEqualTo(moved.target().version());
        assertConflict(() -> port.moveLines(ref(moved.source()), ref(moved.target()), "MV2",
                List.of(line("SO1", "L1", "5"))));
    }

    @Test
    void attendeesKeepTheirNumberByLabelAndMergeMovesLinesAndAttendees() {
        Visit s = open("s", "T1", 2);
        Visit s1 = port.saveAttendees(ref(s), List.of(guest("A"), guest("B")));
        String a = s1.attendees().get(0).attendeeNo();
        Visit s2 = port.saveAttendees(ref(s1), List.of(guest("A")));
        assertThat(s2.attendees()).filteredOn(x -> x.label().equals("A")).singleElement()
                .satisfies(x -> assertThat(x.attendeeNo()).isEqualTo(a));
        assertThat(s2.attendees()).filteredOn(x -> x.label().equals("B")).singleElement()
                .satisfies(x -> assertThat(x.status()).isEqualTo("VOID"));
        Visit s3 = port.attachLines(ref(s2), "OP1", List.of(new LineRef("SO1-" + scope.storeNo(), "L1", BigDecimal.ONE, "EA", a)));

        Visit t = port.saveAttendees(ref(open("t", "T2", 2)), List.of(guest("A")));
        Visit merged = port.merge(ref(s3), ref(t), "MG1");
        assertThat(merged.lines()).singleElement().satisfies(l -> assertThat(l.sourceSeatNo()).isEqualTo(a));
        assertThat(merged.attendees()).extracting(VisitPort.Attendee::attendeeNo).contains(a);
        assertThat(merged.attendees()).extracting(VisitPort.Attendee::label).doesNotHaveDuplicates();
        assertThat(port.get(scope, s.checkNo()).orElseThrow().status()).isEqualTo(VisitPort.MERGED);
        assertThat(port.merge(ref(s3), ref(t), "MG1").checkNo()).isEqualTo(t.checkNo());
        assertConflict(() -> port.merge(ref(s3), ref(open("u", "T3", 2)), "MG2"));
    }

    @Test
    void splitOpensANewVisitFromTheSourceAndReplaysByKey() {
        Visit s = port.attachLines(ref(open("s", "T1", 4)), "OP1",
                List.of(line("SO1", "L1", "1"), line("SO1", "L2", "1")));
        var split = port.split(ref(s), "split-1", "T9", List.of(line("SO1", "L2", "1")));
        assertThat(split.target().splitFromCheckNo()).isEqualTo(s.checkNo());
        assertThat(split.target().resourceNo()).isEqualTo("T9");
        assertThat(split.target().lines()).extracting(VisitPort.Line::lineNo).containsExactly("L2");
        assertThat(split.source().lines()).extracting(VisitPort.Line::lineNo).containsExactly("L1");
        assertThat(port.split(ref(s), "split-1", "T9", List.of()).target().checkNo()).isEqualTo(split.target().checkNo());
    }

    @Test
    void closeRequiresEveryAttachedSubOrderPaidOrVoided() {
        subOrder("SOA", "WAIT_PAY");
        subOrder("SOB", "PAID");
        Visit v = port.attachLines(ref(open("k", "T1", 2)), "OP1", List.of(line("SOA", "L1", "1"), line("SOB", "L1", "1")));
        assertConflict(() -> port.close(ref(v)));
        Visit settling = port.beginSettlement(ref(v));
        assertThat(settling.status()).isEqualTo(VisitPort.SETTLING);
        assertConflict(() -> port.close(ref(settling)));
        main.update("UPDATE `" + trade + "`.ord_store_order SET status='CANCELLED' WHERE store_order_no=?", "SOA-" + scope.storeNo());
        Visit closed = port.close(ref(settling));
        assertThat(closed.status()).isEqualTo(VisitPort.CLOSED);
        assertThat(closed.closedAt()).isNotNull();
        assertConflict(() -> port.close(ref(closed)));
        assertConflict(() -> port.markServiceState(ref(closed), VisitPort.RELEASED));
        Visit toClean = port.markServiceState(ref(closed), VisitPort.TO_CLEAN);
        assertThat(port.markServiceState(ref(toClean), VisitPort.RELEASED).serviceState()).isEqualTo(VisitPort.RELEASED);
    }

    @Test
    void voidOnlyWithoutLinesAndHeaderTransferFollowTheStateMachine() {
        Visit v = open("k", "T1", 2);
        Visit h = port.updateHeader(ref(v), new Header(4, "EMP1", null, "POSTPAY"));
        assertThat(h.partySize()).isEqualTo(4);
        assertThat(h.payMode()).isEqualTo("POSTPAY");
        assertConflict(() -> port.updateHeader(ref(v), new Header(5, null, null, null)));
        Visit moved = port.transferResource(ref(h), "T7");
        assertThat(moved.resourceNo()).isEqualTo("T7");
        Visit voided = port.voidVisit(ref(moved), "walked out");
        assertThat(voided.status()).isEqualTo(VisitPort.VOIDED);
        assertConflict(() -> port.transferResource(ref(voided), "T8"));
        assertThat(port.markServiceState(ref(voided), VisitPort.RELEASED).serviceState()).isEqualTo(VisitPort.RELEASED);

        Visit withLine = port.attachLines(ref(open("k2", "T2", 2)), "OP1", List.of(line("SO9", "L1", "1")));
        assertConflict(() -> port.voidVisit(ref(withLine), "x"));
        assertThat(port.list(new VisitPort.ListQuery(scope, LocalDate.of(2026, 12, 4), List.of(VisitPort.OPEN), null, 0, 50)))
                .extracting(Visit::checkNo).contains(withLine.checkNo()).doesNotContain(voided.checkNo());
    }

    // —— helpers ——

    Visit open(String key, String resource, int party) {
        return port.open(new Open(scope, "U1", key, "DINE", resource, party, "PREPAY", LocalDate.of(2026, 12, 4),
                null, null, null, null, null, null, null, null, 0, null, null, null));
    }

    Ref ref(Visit v) {
        return new Ref(scope, v.checkNo(), v.version(), "U1");
    }

    LineRef line(String batch, String line, String qty) {
        return new LineRef(batch + "-" + scope.storeNo(), line, new BigDecimal(qty), "EA", null);
    }

    static AttendeeInput guest(String label) {
        return new AttendeeInput(label, null, null, null, "ADULT", null, null);
    }

    void subOrder(String no, String status) {
        main.update("INSERT INTO `" + trade + "`.ord_store_order (tenant_no, store_order_no, status) VALUES ('MAIN', ?, ?)",
                no + "-" + scope.storeNo(), status);
    }

    static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    static String uid(int n) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, n);
    }
}
