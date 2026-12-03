package ai.neargo.shop.spi.notify;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 路由表 shop.sms.routes：最长前缀优先、没配的区号不发、写错启动即失败 */
class SmsRoutesTest {

    @Test void routesByLongestPrefix() {
        var routes = SmsRoutes.parse(" +886=mitake , +86=ali, +8869=stub ");
        assertEquals(Optional.of("stub"), routes.channelOf("0912345678"), "+8869 比 +886 长");
        assertEquals(Optional.of("mitake"), routes.channelOf("+886223456789"));
        assertEquals(Optional.of("ali"), routes.channelOf("13800138000"));
        assertEquals(List.of(Map.entry("+86", "ali"), Map.entry("+886", "mitake"), Map.entry("+8869", "stub")), routes.entries());
    }

    @Test void unroutedOrUnrecognisedNumbersHaveNoChannel() {
        var routes = SmsRoutes.parse("+886=mitake");
        assertTrue(routes.channelOf("+6591234567").isEmpty());
        assertTrue(routes.channelOf("13800138000").isEmpty());
        assertTrue(routes.channelOf("not a phone").isEmpty());
        assertTrue(SmsRoutes.parse("").channelOf("0912345678").isEmpty(), "空表 = 全部不发");
        assertTrue(SmsRoutes.parse(null).entries().isEmpty());
    }

    @Test void malformedEntriesFailFast() {
        for (String bad : new String[]{"886=mitake", "+886=wechat", "+886", "+12345=ali", "+886=mitake,+886=ali"}) {
            assertThrows(IllegalArgumentException.class, () -> SmsRoutes.parse(bad), bad);
        }
    }
}
