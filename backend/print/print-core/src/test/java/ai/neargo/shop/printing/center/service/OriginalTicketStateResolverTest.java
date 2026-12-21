package ai.neargo.shop.printing.center.service;

import ai.neargo.shop.print.api.PrintJobStatus;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OriginalTicketStateResolverTest {
    private static final Instant NOW = Instant.parse("2026-12-21T02:00:00Z");
    private final PrintJsonCodec json = new PrintJsonCodec();
    private final RequestMapper requests = mock(RequestMapper.class);
    private final JobMapper jobs = mock(JobMapper.class);
    private final OriginalTicketStateResolver resolver =
            new OriginalTicketStateResolver(
                    new PrintSceneRegistry(json), requests, jobs, Clock.fixed(NOW, ZoneOffset.UTC));
    private final PrintScope scope = new PrintScope("T1", "E1", "S1");

    @Test
    void scenesWithoutOriginalTicketGetNothing() {
        assertNull(resolver.resolve(scope, "KITCHEN", payload("FPF1"), "P1"));
        verify(requests, never()).selectList(any());
    }

    @Test
    void prefersLatestJobOnTheSamePrinter() {
        when(requests.selectList(any())).thenReturn(List.of(request("PR1")));
        // 按 id 倒序：补打的 PJ3 在前
        when(jobs.selectList(any()))
                .thenReturn(List.of(job("PJ3", "P2", "COMPLETED", 5L), job("PJ2", "P1", "ACCEPTED", 4L),
                        job("PJ1", "P1", "FAILED", 2L)));

        var state = resolver.resolve(scope, "KITCHEN_VOID", payload("FPF1"), "P1");

        assertEquals("PJ2", state.jobNo());
        assertEquals(4L, state.revision());
        assertEquals(PrintJobStatus.ACCEPTED, state.status());
        assertEquals(NOW, state.observedAt());
    }

    @Test
    void fallsBackToLatestJobOnAnyPrinter() {
        when(requests.selectList(any())).thenReturn(List.of(request("PR1")));
        when(jobs.selectList(any())).thenReturn(List.of(job("PJ3", "P2", "COMPLETED", 5L)));

        var state = resolver.resolve(scope, "URGE", payload("FPF1"), "P1");

        assertEquals("PJ3", state.jobNo());
        assertEquals(PrintJobStatus.COMPLETED, state.status());
    }

    @Test
    void missingOriginalIsUnknownNotBlocked() {
        when(requests.selectList(any())).thenReturn(List.of());

        var state = resolver.resolve(scope, "KITCHEN_VOID", payload("FPF1"), "P1");

        assertNull(state.jobNo());
        assertEquals(PrintJobStatus.UNKNOWN, state.status());
        assertEquals(NOW, state.observedAt());
    }

    @Test
    void missingOriginalTicketNoIsUnknown() {
        var state = resolver.resolve(scope, "URGE", payload(""), "P1");

        assertEquals(PrintJobStatus.UNKNOWN, state.status());
        verify(requests, never()).selectList(any());
    }

    private JsonNode payload(String originalTicketNo) {
        return json.tree("{\"fields\":{\"originalTicketNo\":\"" + originalTicketNo + "\"}}");
    }

    private static PrnRequest request(String no) {
        var r = new PrnRequest();
        r.setRequestNo(no);
        return r;
    }

    private static PrnJob job(String no, String printer, String stage, long version) {
        var j = new PrnJob();
        j.setJobNo(no);
        j.setPrinterNo(printer);
        j.setDeliveryStage(stage);
        j.setVersion(version);
        return j;
    }
}
