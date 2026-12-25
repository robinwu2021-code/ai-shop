package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.product.policy.CategoryInvSwitches;
import ai.neargo.shop.storedvalue.service.StoredValueDigests;
import ai.neargo.shop.trade.support.DerivedNumbers;
import org.junit.jupiter.api.Test;

/** 由摘要推出、已经落库的编号：前缀、截断与分隔符都不能变。期望值取自改用公共摘要之前的真实输出。 */
class DerivedDigestFormatTest {

    private static final String ZH = "中文门店·珍珠奶茶";

    @Test
    void storedNumbersKeepTheirFormat() {
        assertThat(DerivedNumbers.of("FU", ZH)).isEqualTo("FU82dcb973d360a25de580ccd80e62f5");
        assertThat(CategoryInvSwitches.keyOf(ZH, "C1")).isEqualTo("INVe41ce876caa1f4784d98e899700cc");
        assertThat(StoredValueDigests.hash("a", null, 3L, ZH))
                .isEqualTo("4c7f3e93a3f7fd224fea51cc142a929ceb7a1c253e4644bc344ae2a7d5c50ba3");
    }
}
