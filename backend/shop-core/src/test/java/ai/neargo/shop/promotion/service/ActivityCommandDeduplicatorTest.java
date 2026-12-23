package ai.neargo.shop.promotion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort.ConcurrentRequestException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class ActivityCommandDeduplicatorTest {
    private static final ActivityActor ACTOR = new ActivityActor("MAIN", "M1", "U1", null);
    private final RequestIdempotencyPort receipts = mock(RequestIdempotencyPort.class);
    private final ActivityCommandDeduplicator commands = new ActivityCommandDeduplicator(receipts, new ObjectMapper());

    @Test
    void concurrentFirstRequestIsReportedAsInProgress() {
        when(receipts.execute(anyString(), anyString(), anyString(), anyString(), eq(String.class), any()))
                .thenThrow(new ConcurrentRequestException());
        when(receipts.findCompleted(anyString(), anyString(), anyString(), anyString(), eq(String.class)))
                .thenThrow(new ConcurrentRequestException());

        assertCode(ErrorCode.REQUEST_IN_PROGRESS, () -> execute(ACTOR, "KEY"));
        assertCode(ErrorCode.REQUEST_IN_PROGRESS,
                () -> commands.replay(ACTOR, "ACTIVITY_STATUS", "KEY", "payload", String.class));
    }

    @Test
    void malformedKeyIsRejectedBeforeAnyReceipt() {
        assertCode(ErrorCode.BAD_REQUEST, () -> execute(ACTOR, null));
        assertCode(ErrorCode.BAD_REQUEST, () -> execute(ACTOR, " KEY"));
        verifyNoInteractions(receipts);
    }

    @Test
    void requestDigestBindsTenantAndEntity() {
        execute(ACTOR, "KEY");
        execute(new ActivityActor("OTHER", "M1", "U1", null), "KEY");
        execute(new ActivityActor("MAIN", "M2", "U1", null), "KEY");

        var digests = ArgumentCaptor.forClass(String.class);
        verify(receipts, times(3)).execute(eq("KEY"), eq("ACTIVITY_STATUS"), eq("U1"), digests.capture(),
                eq(String.class), any());
        assertThat(digests.getAllValues()).doesNotHaveDuplicates();
    }

    private String execute(ActivityActor actor, String key) {
        return commands.execute(actor, "ACTIVITY_STATUS", key, "payload", "ACT-1", String.class, () -> "reply");
    }

    private static void assertCode(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
