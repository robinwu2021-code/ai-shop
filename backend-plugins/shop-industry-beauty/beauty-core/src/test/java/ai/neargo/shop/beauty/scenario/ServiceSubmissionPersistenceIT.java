package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.dao.DuplicateKeyException;

class ServiceSubmissionPersistenceIT extends BeautyExecutionFixture {
    @BeforeEach
    void database() throws Exception {
        initialize("BtyServiceSubmission");
        submission("SUB", "OPEN", "S", "RECEIVED");
    }

    private void submission(String number, String action, String store, String status) {
        seed("bty_service_submission", "submission_no", number, "store_no", store, "action", action,
                "request_key_hash", "a".repeat(64), "payload_hash", "b".repeat(64), "status", status,
                "frozen_command", "{\"originalSourceNo\":\"ORDER\"}", "next_retry_at", T0);
    }

    @Test
    void sameRequestReturnsOriginalPayloadAndFrozenSourceCommand() {
        runner().run(context -> {
            Object intent = call(context, "ServiceSubmissionMapper", "selectByRequestKey", "E", "S", "a".repeat(64));
            var fields = new BeanWrapperImpl(intent);
            assertThat(fields.getPropertyValue("payloadHash")).isEqualTo("b".repeat(64));
            assertThat((String) fields.getPropertyValue("frozenCommand")).contains("ORDER");
            assertThat(call(context, "ServiceSubmissionMapper", "selectByRequestKey", "E", "OTHER", "a".repeat(64)))
                    .isNull();
            Object changed = row("BtyServiceSubmission", "entityNo", "E", "submissionNo", "DUP", "storeNo", "S",
                    "action", "OPEN", "requestKeyHash", "a".repeat(64), "payloadHash", "c".repeat(64),
                    "status", "RECEIVED", "frozenCommand", "{\"changed\":true}");
            assertThatThrownBy(() -> industryTx(context, () -> mapper(context, "ServiceSubmissionMapper").insert(changed)))
                    .isInstanceOf(DuplicateKeyException.class);
            Object original = call(context, "ServiceSubmissionMapper", "selectByRequestKey", "E", "S", "a".repeat(64));
            assertThat(new BeanWrapperImpl(original).getPropertyValue("payloadHash")).isEqualTo("b".repeat(64));
        });
    }

    @Test
    void rejectsAmbiguousRequestHashAcrossActionsInsteadOfPickingOne() {
        submission("OTHER", "ADD", "S", "RECEIVED");
        runner().run(context -> assertThatThrownBy(() -> call(context, "ServiceSubmissionMapper", "selectByRequestKey",
                "E", "S", "a".repeat(64))).hasStackTraceContaining("TooManyResultsException"));
    }

    @Test
    void optionalWorkOrderMustBelongToSameEntityAndStore() {
        workOrder("W", "OTHER");
        sql.execute("UPDATE bty_service_submission SET work_order_no='W'");
        runner().run(context -> {
            assertThat(industryTx(context, () -> call(context, "ServiceSubmissionMapper", "selectScopedForUpdate",
                    "E", "S", "SUB"))).isNull();
        });
    }

    @Test
    void actualEntityInsertUsesPrimaryAudit() {
        runner().run(context -> {
            Object intent = row("BtyServiceSubmission", "entityNo", "E", "submissionNo", "NEW", "storeNo", "S",
                    "action", "ADD", "requestKeyHash", "c".repeat(64), "payloadHash", "d".repeat(64),
                    "status", "RECEIVED", "frozenCommand", "{}");
            assertThat(industryTx(context, () -> mapper(context, "ServiceSubmissionMapper").insert(intent))).isOne();
            assertThat(sql.queryForObject("SELECT created_by FROM bty_service_submission WHERE submission_no='NEW'",
                    String.class)).isEqualTo("ACTOR");
        });
    }
}
