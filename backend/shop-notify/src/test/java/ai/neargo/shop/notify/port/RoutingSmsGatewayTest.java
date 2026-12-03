package ai.neargo.shop.notify.port;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.shop.spi.notify.SmsPort;
import ai.neargo.shop.spi.notify.SmsPort.SmsException;
import ai.neargo.shop.spi.notify.SmsRoutes;
import ai.neargo.shop.spi.notify.SmsRouting;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 按收件号码区号分渠道（TDD-短信按号码区号路由 AC2 / AC3） */
class RoutingSmsGatewayTest {
    private final SmsPort mitake = mock(SmsPort.class);
    private final SmsPort ali = mock(SmsPort.class);

    private RoutingSmsGateway gateway(String routes, Map<String, SmsPort> channels) {
        return new RoutingSmsGateway(SmsRoutes.parse(routes), channels);
    }

    @Test void routesByLongestPrefix() {
        var g = gateway("+886=mitake,+86=ali", Map.of("mitake", mitake, "ali", ali));
        g.sendOtp("0912345678", "111111");
        g.sendOtp("13800138000", "222222");
        verify(mitake).sendOtp("0912345678", "111111");
        verify(ali).sendOtp("13800138000", "222222");
        verifyNoMoreInteractions(mitake, ali);
    }

    @Test void allMessageKindsAreRouted() {
        var g = gateway("+886=mitake", Map.of("mitake", mitake, "ali", ali));
        String tw = "+886912345678";
        g.sendOtp(tw, "1", "OTP", "op");
        g.sendOtpForScene(tw, "1", "LOGIN", "OTP", "op");
        g.requireOtpScene(tw, "LOGIN");
        g.sendOrderPaid(tw, "S1", "9.90");
        g.sendAfterSaleApplied(tw, "A1");
        g.sendShipToRecipient(tw, "Amy", "https://t");
        verify(mitake).sendOtp(tw, "1", "OTP", "op");
        verify(mitake).sendOtpForScene(tw, "1", "LOGIN", "OTP", "op");
        verify(mitake).requireOtpScene(tw, "LOGIN");
        verify(mitake).sendOrderPaid(tw, "S1", "9.90");
        verify(mitake).sendAfterSaleApplied(tw, "A1");
        verify(mitake).sendShipToRecipient(tw, "Amy", "https://t");
        verifyNoInteractions(ali);
    }

    @Test void unroutedNumberIsRejectedWithoutCallingAnyChannel() {
        var g = gateway("+886=mitake,+86=ali", Map.of("mitake", mitake));
        for (String phone : List.of("+6591234567", "13800138000", "not a phone")) {
            assertEquals(RoutingSmsGateway.ROUTE_MISSING,
                    assertThrows(SmsException.class, () -> g.sendOtp(phone, "1")).getMessage(), phone);
            assertTrue(g.readyChannelOf(phone).isEmpty(), phone);
        }
        verifyNoInteractions(mitake, ali);
    }

    @Test void routesReportWhichChannelsAreReady() {
        var g = gateway("+886=mitake,+86=ali", Map.of("mitake", mitake));
        assertEquals(List.of(new SmsRouting.Route("+86", "ali", false), new SmsRouting.Route("+886", "mitake", true)), g.routes());
    }
}
