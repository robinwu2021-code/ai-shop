package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.marketing.PosActivityPort.Line;
import java.util.List;
import org.junit.jupiter.api.Test;

class BenefitCartTest {
    private final BenefitCart cart = new BenefitCart(List.of(
            new BenefitCart.Item("G1", "C1", 3, 1000), new BenefitCart.Item("G2", "C2", 2, 800)));

    /** 1000 / 3 除不尽：两份 333、一份 334，合计仍是 1000 */
    @Test
    void unevenLineIsSplitSoTheGoodsTotalStaysExact() {
        assertThat(cart.lines()).containsExactly(new Line("G1", "C1", 2, 333), new Line("G1", "C1", 1, 334),
                new Line("G2", "C2", 2, 400));
        assertThat(cart.lines().stream().mapToLong(l -> l.quantity() * l.unitPriceMinor()).sum()).isEqualTo(1800);
    }

    @Test
    void weightsComeBackPerOrderLine() {
        assertThat(cart.weights(new long[] {666, 334, 800})).containsExactly(1000, 800);
    }

    @Test
    void discountedLinesStepAsideWhole() {
        assertThat(cart.lines(new long[] {50, 0})).containsExactly(new Line("", null, 0, 0),
                new Line("", null, 0, 0), new Line("G2", "C2", 2, 400));
    }
}
