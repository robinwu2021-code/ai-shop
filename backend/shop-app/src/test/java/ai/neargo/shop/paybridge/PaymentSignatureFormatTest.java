package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.pay.client.P3Proof;
import ai.neargo.shop.pay.client.PayBizInternalApi.TerminalBinding;
import java.time.Clock;
import org.junit.jupiter.api.Test;

/** 与支付侧约定的签名和编号格式。期望值取自改用公共原语之前的真实输出，变了对方就验不过。 */
class PaymentSignatureFormatTest {

    private static final String ZH = "中文门店·珍珠奶茶";
    private static final String KEY = "0123456789abcdef0123456789abcdef";

    @Test
    void signaturesAndNumbersKeepTheirFormat() {
        var properties = new PaymentCollectionProperties();
        properties.setSecret(KEY);
        properties.setCursorSecret(KEY);
        assertThat(new PaymentCollectionSecurity(properties, Clock.systemUTC()).signature("1", "n", "SANDBOX", ZH))
                .isEqualTo("bd9c93610c849855a06a2424750ae599990918cbc6f8808ae129ea1c39411b3d");
        assertThat(CollectionNumbers.of("SOC", "a", ZH)).isEqualTo("SOC7CE416C06291B1059EB40C6D2D5DE");
        var binding = new TerminalBinding(ZH + 1, ZH + 2, ZH + 3, ZH + 4, ZH + 5, ZH + 6);
        assertThat(P3Proof.issue(KEY, binding, 1767225600L))
                .isEqualTo("1767225600.asjJh0NoDHFu4jVGNYFYonnPZ-vLYqc04gnIMlSVeE4");
    }
}
