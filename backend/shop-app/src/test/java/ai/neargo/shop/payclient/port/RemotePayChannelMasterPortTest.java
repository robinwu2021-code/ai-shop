package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.pay.client.PayCatalogInternalApi;
import ai.neargo.shop.pay.client.PayCatalogInternalApi.CatalogChannel;
import ai.neargo.shop.spi.pay.PayChannelMasterPort.ChannelBrief;
import ai.neargo.svc.client.ServiceCallException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

/**
 * 通道目录接回 near-pay v2（TDD-主应用对接near-pay-v2 S5）：五个方法与 near-pay 目录字段的映射，
 * 市场码按本形态归一到台湾，没有的渠道给空、不兜底，其他失败不吞。
 */
class RemotePayChannelMasterPortTest {

    private final PayCatalogInternalApi api = mock(PayCatalogInternalApi.class);
    private final RemotePayChannelMasterPort port = new RemotePayChannelMasterPort(api, new TaiwanMarketPort());

    private static CatalogChannel ch(String code, boolean enabled, boolean payable, List<String> currencies) {
        return new CatalogChannel(code, code + "名", "TW", "ONLINE", "ACTIVE", enabled, payable, 1, currencies,
                List.of("JSAPI", "APP"), List.of());
    }

    @Test
    void listsFollowEnabledAndPayableAndMarketIsNormalisedToTaiwan() {
        when(api.channels("TW")).thenReturn(List.of(ch("LINEPAY", true, true, List.of("TWD")),
                ch("JKOPAY", true, false, List.of("TWD")), ch("OFF", false, false, List.of())));

        assertThat(port.enabledChannels("CN")).containsExactly("LINEPAY", "JKOPAY");
        assertThat(port.payableChannels("TW")).containsExactly("LINEPAY");
        assertThat(port.enabledBriefs("TW")).containsExactly(
                new ChannelBrief("LINEPAY", "LINEPAY名", true, List.of("JSAPI", "APP")),
                new ChannelBrief("JKOPAY", "JKOPAY名", true, List.of("JSAPI", "APP")));
        verify(api, org.mockito.Mockito.times(3)).channels("TW");
    }

    @Test
    void blankMarketMeansAllRegions() {
        when(api.channels(isNull())).thenReturn(List.of(ch("LINEPAY", true, true, List.of("TWD"))));
        assertThat(port.enabledChannels(" ")).containsExactly("LINEPAY");
    }

    @Test
    void currencyOnlyWhenExactlyOneAndUnknownChannelIsEmptyNotDefaulted() {
        when(api.channel("LINEPAY")).thenReturn(ch("LINEPAY", true, true, List.of("TWD")));
        when(api.channel("MULTI")).thenReturn(ch("MULTI", true, true, List.of("TWD", "USD")));
        when(api.channel("NONE")).thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

        assertThat(port.currencyOf("LINEPAY")).isEqualTo("TWD");
        assertThat(port.currencyOf("MULTI")).isNull();
        assertThat(port.currencyOf("NONE")).isNull();
        assertThat(port.payMethodsOf("LINEPAY")).containsExactly("JSAPI", "APP");
        assertThat(port.payMethodsOf("NONE")).isEmpty();
        assertThat(port.currencyOf(null)).isNull();
    }

    @Test
    void otherFailuresAreNotSwallowed() {
        when(api.channels("TW")).thenThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        assertThatThrownBy(() -> port.payableChannels("TW")).isInstanceOf(ServiceCallException.class);
    }
}
