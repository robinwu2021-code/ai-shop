package ai.neargo.shop.scenario;

import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 支付方式这条链的通道那一头（S13）：通道支持哪些方式，读得出来、不兜底。
 *
 * <p>通道目录在 near-pay（{@code /internal/pay/v2/catalog/channels}），测试里由 {@code support/FakeNearPayCatalog}
 * 顶替 HTTP 客户端，{@code RemotePayChannelMasterPort} 照常走。进件开户把方式写进 {@code mch_payment_merchant} 那一头
 * 随内嵌支付的进件网关删除（2026-12-03），由 near-pay 负责，不在这里测。
 */
@SpringBootTest
@ActiveProfiles("test")
class PayMethodsWiredThroughTest {

    @Autowired
    private PayChannelMasterPort channelPort;

    @Test
    @DisplayName("★★★ 通道那份清单读得出来，且不带反斜杠")
    void channelMethodsParseAcrossDialects() {
        var ms = channelPort.payMethodsOf("WECHAT");

        assertThat(ms)
                .as("通道支持的方式读成了空 —— 下游那份商家清单就永远写不进去，"
                        + "而空集在交集逻辑里正好当「未配置」跳过，一路都不报错")
                .isNotEmpty();
        assertThat(ms).contains("JSAPI");
        assertThat(ms).allSatisfy(m -> assertThat(m).doesNotContain("\\"));
    }

    @Test
    @DisplayName("★★ 查不到的通道给空列表，不兜一份默认 —— 兜了就是替一个不存在的通道承诺能力")
    void unknownChannelGivesEmpty() {
        assertThat(channelPort.payMethodsOf("NO_SUCH_CHANNEL")).isEmpty();
        assertThat(channelPort.payMethodsOf(null)).isEmpty();
    }
}
