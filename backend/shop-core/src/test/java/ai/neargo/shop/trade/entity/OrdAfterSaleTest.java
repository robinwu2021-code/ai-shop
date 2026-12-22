package ai.neargo.shop.trade.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrdAfterSaleTest {

    /** 正式库这一列必填、默认 0：读到 0 仍是「未核定」，否则核准会按 0 元算 */
    @Test
    void zeroApprovedAmountMeansNotApprovedYet() {
        OrdAfterSale as = new OrdAfterSale();
        assertThat(as.getApprovedMinor()).isNull();
        as.setApprovedMinor(0L);
        assertThat(as.getApprovedMinor()).isNull();
        as.setApprovedMinor(800L);
        assertThat(as.getApprovedMinor()).isEqualTo(800L);
    }
}
