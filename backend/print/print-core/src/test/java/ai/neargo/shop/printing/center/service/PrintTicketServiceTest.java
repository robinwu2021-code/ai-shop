package ai.neargo.shop.printing.center.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.PrintActor;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintSourceDataScopes;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.service.impl.PrintTicketServiceImpl;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class PrintTicketServiceTest {
    private final PrintJsonCodec json = new PrintJsonCodec();

    private PrintFact fact(String scene, String type, String no, String fields) {
        FrozenJson payload = json.freeze("{\"fields\":" + fields + "}");
        return new PrintFact(new PrintFactRef("MAIN", "E", "S", type, no, "1", scene, payload.sha256()), null, null,
                "MANUAL", no, Instant.EPOCH, 1, payload, Printability.READY, null, List.of());
    }

    /** TDD-美业核心流程补齐-第三批 AC11：按项出的单带上是哪一项，别的单据没有。 */
    @Test
    void ticketsSayWhichServiceTaskTheyAreFor() {
        var facts = List.of(fact("SERVICE_START", "SERVICE_TASK", "F1", "{\"serviceTaskNo\":\"T1\"}"),
                fact("SERVICE_START", "SERVICE_TASK", "F2", "{\"serviceTaskNo\":\"T2\"}"),
                fact("SERVICE_ORDER", "SERVICE_TASK", "F3", "{}"));
        var source = mock(PrintSourceFactsPort.class);
        when(source.sourceTypes()).thenReturn(Set.of("SERVICE_TASK"));
        when(source.referencesByOrder(any(), any())).thenReturn(facts.stream().map(PrintFact::ref).toList());
        facts.forEach(fact -> when(source.snapshot(fact.ref())).thenReturn(fact));
        var service = new PrintTicketServiceImpl(new PrintSourceRegistry(List.of(source)), null, null, null,
                mock(RequestMapper.class), null, null, null, json, mock(PlatformTransactionManager.class));
        var tickets = service.list("W1", null, new PrintActor("MAIN", "E", "S", "MERCHANT", "A", null,
                PrintSourceDataScopes.required("SERVICE_TASK")));
        assertEquals(Arrays.asList("T1", "T2", null), tickets.stream().map(ticket -> ticket.serviceTaskNo()).toList());
    }
}
