package ai.neargo.shop.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.platform.impl.MarketPhonePolicyServiceImpl;
import ai.neargo.shop.platform.port.SmsAdmissionPortImpl;
import ai.neargo.shop.spi.notify.SmsRoutes;
import ai.neargo.shop.spi.notify.SmsRouting;
import ai.neargo.shop.spi.pay.MarketPort;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 联系人校验与实例市场仍按市场；短信能不能发只看号码区号路由（TDD-短信按号码区号路由）。 */
class MarketPhonePolicyServiceTest {

    /** 路由表 + 已就绪渠道的测试替身：与生产网关同一套 {@link SmsRoutes} 解析 */
    static SmsRouting routing(String routes, Set<String> readyChannels) {
        var table = SmsRoutes.parse(routes);
        return new SmsRouting() {
            @Override public Optional<String> readyChannelOf(String phone) {
                return table.channelOf(phone).filter(readyChannels::contains);
            }
            @Override public List<Route> routes() {
                return table.entries().stream().map(e -> new Route(e.getKey(), e.getValue(), readyChannels.contains(e.getValue()))).toList();
            }
        };
    }

    @SuppressWarnings("unchecked")
    private MarketPhonePolicyService service(SmsRouting routing, String instanceMarket, String... marketsPresent) {
        var markets = mock(MarketPort.class);
        var rows = Arrays.stream(marketsPresent).map(m -> new MarketPort.MarketBrief(m, m, "TWD", 2, "Asia/Taipei", 1, true)).toList();
        when(markets.find(anyString())).thenAnswer(x -> rows.stream().filter(r -> r.market().equals(x.getArgument(0))).findFirst());
        ObjectProvider<SmsRouting> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(routing);
        when(provider.getObject()).thenReturn(routing);
        return new MarketPhonePolicyServiceImpl(markets, provider, instanceMarket);
    }

    @Test void instanceUsesTheConfiguredRegionAndNeverThrowsWhenTheMarketIsMissing() {
        var s = service(routing("", Set.of()), "TW", "TW");
        assertEquals("TW", s.instancePolicy().market());
        var missing = service(routing("", Set.of()), "CN", "TW").instancePolicy();
        assertEquals("CN", missing.market());
        assertFalse(missing.marketEnabled());
    }

    @Test void taiwanRecordsRawOrMissingContactWhileMainlandKeepsItsFormat() {
        var s = service(routing("+886=mitake", Set.of("mitake")), "TW", "TW", "CN");
        assertTrue(s.policy("TW").recordOnly());
        assertDoesNotThrow(() -> s.validateContact("TW", "09 1234 5678 / 分机"));
        assertDoesNotThrow(() -> s.validateContact("TW", null));
        assertFalse(s.policy("CN").recordOnly());
        assertDoesNotThrow(() -> s.validateContact("CN", "13800138000"));
        assertThrows(BizException.class, () -> s.validateContact("CN", "000"));
        assertThrows(BizException.class, () -> s.policy("XX"));
    }

    @Test void smsFlagsAreDerivedFromTheRoutingTableNotFromASetting() {
        var s = service(routing("+886=mitake,+86=ali", Set.of("mitake")), "TW", "TW", "CN");
        assertTrue(s.policy("TW").smsVerificationEnabled());
        assertTrue(s.policy("TW").smsChannelReady());
        assertFalse(s.policy("CN").smsVerificationEnabled(), "+86 路由到阿里但本部署没配阿里凭证");
        assertFalse(s.policy("CN").smsChannelReady());
    }

    @Test void consumerPortDelegatesRegionalRulesWithoutGrantingNewCapabilities() {
        var platform = mock(MarketPhonePolicyService.class);
        var policy = new MarketPhonePolicyService.Policy("TW", "+886", true, false, false, true);
        when(platform.instancePolicy()).thenReturn(policy);
        when(platform.validateContact("TW", "raw / extension")).thenReturn(policy);
        var port = new ai.neargo.shop.platform.port.MarketContactPolicyPortImpl(platform);
        assertSame(policy, port.instancePolicy());
        assertSame(policy, port.validateContact("TW", "raw / extension"));
        verify(platform).validateContact("TW", "raw / extension");
    }

    // ── 准入（AC1 / AC3）：只看号码区号，与实例市场无关 ──

    @Test void cnNumberIsAdmittedRegardlessOfInstanceMarket() {
        var admission = new SmsAdmissionPortImpl(routing("+886=mitake,+86=ali", Set.of("mitake", "ali")));
        assertDoesNotThrow(() -> admission.requireSmsEnabled("13800138000"));
        assertDoesNotThrow(() -> admission.requireSmsEnabled("+8613800138000"));
        for (String tw : List.of("0912345678", "+886912345678", "+886 912-345-678")) {
            assertDoesNotThrow(() -> admission.requireSmsEnabled(tw), tw);
        }
    }

    @Test void unroutedOrUnreadyNumbersAreRejected() {
        var admission = new SmsAdmissionPortImpl(routing("+886=mitake,+86=ali", Set.of("mitake")));
        for (String phone : List.of("+6591234567", "13800138000", "091234567", "not a phone")) {
            assertEquals(ErrorCode.SMS_VERIFICATION_DISABLED,
                    assertThrows(BizException.class, () -> admission.requireSmsEnabled(phone), phone).errorCode());
        }
        var empty = new SmsAdmissionPortImpl(routing("", Set.of("mitake", "ali")));
        assertThrows(BizException.class, () -> empty.requireSmsEnabled("0912345678"));
    }
}
