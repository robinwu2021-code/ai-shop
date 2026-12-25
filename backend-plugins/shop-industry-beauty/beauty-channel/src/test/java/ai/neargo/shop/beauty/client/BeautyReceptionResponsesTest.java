package ai.neargo.shop.beauty.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import ai.neargo.shop.beauty.dto.ArrivalChallengeVO;
import ai.neargo.shop.beauty.dto.CustomerGatesVO;
import ai.neargo.shop.beauty.dto.CustomerIdentityVO;
import ai.neargo.shop.beauty.dto.GuestClaimVO;
import ai.neargo.shop.beauty.dto.GuestRegistrationVO;
import ai.neargo.shop.beauty.dto.MyWorkOrderVO;
import ai.neargo.shop.beauty.dto.OperationVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.WorkOrderBillVO;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.spi.BeautyReceptionInternalApi;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.security.InternalCall;
import ai.neargo.shop.spi.security.InternalRequestBinding;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

/** Actual beauty DTOs preserve historical values while rejecting invented transport success. */
class BeautyReceptionResponsesTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static InternalCall<?> call(String action, String target) {
        return new InternalCall<>(
                new InternalRequestBinding(
                        1,
                        "TEST",
                        action,
                        new DelegatedIdentity("MAIN", "MERCHANT", "USR", "actor"),
                        "E",
                        "S",
                        target),
                new BeautyReceptionInternalApi.OperationRef("O"));
    }

    private static WorkOrderTaskVO task(String number) {
        return new WorkOrderTaskVO(
                number,
                null,
                1,
                "SKU",
                "D",
                BigDecimal.ONE,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                "COUNT",
                "WAITING",
                0,
                "UNASSIGNED",
                "UNBOUND",
                false,
                null,
                null,
                null,
                List.of(),
                new WorkOrderTaskSnapshotVO(
                        1,
                        "G",
                        "SKU",
                        "D",
                        "a".repeat(64),
                        60,
                        0,
                        0,
                        List.of(),
                        List.of(),
                        List.of()),
                List.of(),
                List.of(),
                List.of("READ"));
    }

    @Test
    void detailsRequireTheSameOrderedTaskIdentitiesAsTheirRoot() {
        var root =
                new WorkOrderVO(
                        "W",
                        "A",
                        1,
                        "OPEN",
                        null,
                        "UNBOUND",
                        "O",
                        "SUCCEEDED",
                        List.of("T", "T2"),
                        OffsetDateTime.parse("2026-10-20T10:00:00Z"));
        var correct = List.of(task("T"), task("T2"));
        var good =
                new WorkOrderDetailVO(
                        root, new CustomerIdentityVO("USER", "U"), 1, correct, List.of());
        assertThat(BeautyReceptionResponses.require(call("GET_WORK_ORDER", "W"), good))
                .isSameAs(good);
        var mine = new MyWorkOrderVO(root, 1, correct, List.of());
        assertThat(BeautyReceptionResponses.require(call("GET_MY_WORK_ORDER", "W"), mine))
                .isSameAs(mine);
        var invalid =
                List.of(
                        List.<WorkOrderTaskVO>of(),
                        List.of(task("T")),
                        List.of(task("T"), task("FOREIGN")),
                        List.of(task("T"), task("T")),
                        List.of(task("T"), task("T2"), task("EXTRA")),
                        List.of(task("T2"), task("T")));
        assertAll(
                invalid.stream()
                        .flatMap(
                                tasks ->
                                        Stream.of(
                                                new WorkOrderDetailVO(
                                                        root,
                                                        new CustomerIdentityVO("USER", "U"),
                                                        1,
                                                        tasks,
                                                        List.of()),
                                                new MyWorkOrderVO(root, 1, tasks, List.of())))
                        .map(
                                detail ->
                                        () ->
                                                assertThatThrownBy(
                                                                () ->
                                                                        BeautyReceptionResponses
                                                                                .require(
                                                                                        call(
                                                                                                "DETAIL",
                                                                                                "W"),
                                                                                        detail))
                                                        .isInstanceOf(
                                                                IllegalArgumentException.class)));
    }

    /** 单独部署时两个顾客开关原样传回；旧的美业服务没回这个字段，是「不知道」，不当成关着。 */
    @Test
    void detailKeepsTheCustomerGatesAndAnOlderServerSaysNothing() {
        var root = new WorkOrderVO("W", "A", 1, "OPEN", null, "UNBOUND", "O", "SUCCEEDED", List.of("T"),
                OffsetDateTime.parse("2026-10-20T10:00:00Z"));
        var plain = new WorkOrderDetailVO(root, new CustomerIdentityVO("USER", "U"), 1, List.of(task("T")), List.of());
        var sent = (ObjectNode) JSON.valueToTree(plain.withCustomerGates(new CustomerGatesVO(true, false)));
        var call = call("GET_WORK_ORDER", "W");
        assertThat(BeautyReceptionResponses.require(call, JSON.treeToValue(sent, WorkOrderDetailVO.class))
                .customerGates()).isEqualTo(new CustomerGatesVO(true, false));
        sent.remove("customerGates");
        assertThat(BeautyReceptionResponses.require(call, JSON.treeToValue(sent, WorkOrderDetailVO.class))
                .customerGates()).isNull();
    }

    @Test
    void preservesPersistedClaimRevisionExpiredChallengeAndSchema2Operation() {
        var claim = new GuestClaimVO("O", "G", "U", 7L, "SUCCEEDED", null);
        assertThatCode(() -> BeautyReceptionResponses.require(call("CLAIM_GUEST", "G"), claim))
                .doesNotThrowAnyException();
        assertThat(
                        BeautyReceptionResponses.require(call("CLAIM_GUEST", "G"), claim)
                                .claimRevision())
                .isEqualTo(7);
        var issued = OffsetDateTime.parse("2020-01-01T00:00:00Z");
        var challenge =
                new ArrivalChallengeVO("CH", "S", "k".repeat(43), issued, issued.plusSeconds(90));
        assertThat(
                        BeautyReceptionResponses.require(
                                call("ISSUE_ARRIVAL_CHALLENGE", null), challenge))
                .isSameAs(challenge);
        // 旧送审、开工准备不再是操作：独立部署的另一端若送来就是协议不一致
        var retired = new OperationVO("O", null, "PENDING", "SUBMIT_SOURCE", "RETRY", "W", null);
        assertThatThrownBy(() -> BeautyReceptionResponses.require(call("GET_OPERATION", "O"), retired))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 柜台与预约的门店订单送审都认；旧送审动作拒绝。 */
    @Test
    void submissionActionsAreStoreOrdersOnly() {
        for (String action : List.of(ServiceSubmissionVO.STORE_SALE, ServiceSubmissionVO.APPOINTMENT_PREPAY)) {
            var sale = submission(action);
            assertThat(BeautyReceptionResponses.require(call("SUBMIT_SERVICES", "W"), sale)).isSameAs(sale);
        }
        for (String action : List.of("SUBMIT_SOURCE", "ADD_SOURCE", "RECOVERY")) {
            assertThatThrownBy(() -> BeautyReceptionResponses.require(call("SUBMIT_SERVICES", "W"),
                    submission(action))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static ServiceSubmissionVO submission(String action) {
        return new ServiceSubmissionVO("SUB", "W", action, 1, 1, 1, "BOUND", "AWAITING_PAYMENT", List.of(),
                "GET_SUBMISSION", List.of(), "AWAITING_PAYMENT", null);
    }

    @Test
    void preservesActualNullableBillAndRejectsMissingSuccessIdentity() {
        var source =
                new SourceBillVO(
                        "CO",
                        "ORDER",
                        "SO",
                        "CNY",
                        null,
                        null,
                        null,
                        null,
                        null,
                        "WHOLE_SOURCE",
                        List.of(),
                        false,
                        List.of("SOURCE_UNAVAILABLE"),
                        "STORE_SALE",
                        "RETAIL_STORE_ORDER",
                        SourceBillVO.KIND_STORE_SALE,
                        "SO",
                        null,
                        null,
                        "AWAITING_PAYMENT",
                        List.of());
        var bill =
                new WorkOrderBillVO(
                        "W",
                        1,
                        "mark",
                        Instant.parse("2020-01-01T00:00:00Z"),
                        List.of(source),
                        List.of(),
                        false,
                        List.of("UNKNOWN"));
        assertThatCode(() -> BeautyReceptionResponses.require(call("GET_BILL", "W"), bill))
                .doesNotThrowAnyException();
        assertThat(
                        BeautyReceptionResponses.require(call("GET_BILL", "W"), bill)
                                .sources()
                                .getFirst()
                                .dueMinor())
                .isNull();
        assertThatThrownBy(() -> BeautyReceptionResponses.require(call("GET_BILL", "OTHER"), bill))
                .isInstanceOf(IllegalArgumentException.class);
        var missing = new GuestRegistrationVO(null, null, null, null, null, "SUCCEEDED", null);
        assertThatThrownBy(
                        () ->
                                BeautyReceptionResponses.require(
                                        call("REGISTER_GUEST", null), missing))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
