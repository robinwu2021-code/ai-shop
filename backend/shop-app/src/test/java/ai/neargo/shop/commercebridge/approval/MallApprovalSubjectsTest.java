package ai.neargo.shop.commercebridge.approval;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.shop.commercebridge.PlatstoreCalls;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class MallApprovalSubjectsTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final PlatstoreCalls mall = mock(PlatstoreCalls.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final MallGateSubject.Sources sources;

    MallApprovalSubjectsTest() {
        var directory = mock(StoreDirectoryPort.class);
        when(directory.cards(List.of("S"))).thenReturn(Map.of("S",
                new StoreDirectoryPort.StoreCard("S", "店", "E", null, "ACTIVE", true, null, null, null, null, 0, 0)));
        beans.registerSingleton("storeDirectoryPortImpl", directory);
        beans.registerSingleton("mall", mall);
        sources = new MallGateSubject.Sources(beans.getBeanProvider(PlatstoreCalls.class), beans);
    }

    private void answer(String query, String subject, String body) {
        when(mall.query(eq(query), eq(Map.of("store", "S", "order", "O", "subject", subject)), any(Class.class)))
                .thenAnswer(call -> body == null ? null : json.readValue(body, (Class<?>) call.getArgument(2)));
    }

    @Test
    void scopesComeFromTheHostAndApprovalStateFromTheMall() {
        var offline = new MallOfflinePaymentApprovalSubject(sources);
        var action = new MallGateSubject.Ref("MAIN", "S", "O", "A");
        answer("approval/offline", "A", "{\"state\":\"3:PENDING|A=1\",\"awaiting\":true}");
        assertEquals(Set.of("merchant:E", "store:S"), offline.scopes(action));
        assertEquals("3:PENDING|A=1", offline.state(action));
        assertTrue(offline.awaiting(action));

        var refunds = new MallRefundApprovalSubject(sources);
        var refund = new MallGateSubject.Ref("MAIN", "S", "O", "R");
        answer("approval/refund", "R", "{\"version\":1,\"status\":\"REQUESTED\",\"reason\":\"reason\",\"requestedCashMinor\":25}");
        assertEquals("1:REQUESTED", refunds.state(refund));
        assertTrue(refunds.awaiting(refund));
        answer("approval/refund", "R", null);
        assertNull(refunds.state(refund));
        assertFalse(refunds.awaiting(refund));
    }

    @Test
    void unreachableMallNeitherReleasesNorExpiresTheApproval() {
        when(mall.query(anyString(), any(), any(Class.class))).thenThrow(new MallException("CHECK_UNAVAILABLE"));
        var refunds = new MallRefundApprovalSubject(sources);
        var proposal = Map.<String, Object>of("reviewQuoteNo", "Q");
        assertThrows(MallException.class, () -> refunds.apply("MAIN:S:O:R", 1, proposal));
        assertThrows(MallException.class, () -> refunds.awaiting(MallGateSubject.Ref.parse("OTHER:S:O:R")));
    }
}
