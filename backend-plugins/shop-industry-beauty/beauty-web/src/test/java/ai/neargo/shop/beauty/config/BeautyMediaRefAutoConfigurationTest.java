package ai.neargo.shop.beauty.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 售后照片在行业库，交给平台图片回收时要说对库、表、列。 */
class BeautyMediaRefAutoConfigurationTest {
    @Test
    void declaresAftersalePhotosOnTheIndustryHandle() {
        var refs = new BeautyMediaRefAutoConfiguration().beautyMediaRefDeclaration().refs();
        assertThat(refs.stream().map(r -> r.module() + ":" + r.table() + "." + r.column() + "#" + r.keyColumn()))
                .containsExactly("industry:bty_service_aftersale.images#aftersale_no");
    }
}
