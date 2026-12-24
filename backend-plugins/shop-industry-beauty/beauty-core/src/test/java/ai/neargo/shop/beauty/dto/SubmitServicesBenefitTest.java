package ai.neargo.shop.beauty.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.dto.SubmitServicesReq.BenefitChoice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.Reprice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.common.BizException;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SubmitServicesBenefitTest {
    private static final CounterCustomerRef MEMBER = new CounterCustomerRef("USER", "M1", null, null);
    private static final CounterCustomerRef GUEST =
            new CounterCustomerRef("GUEST", null, "G1", "a".repeat(43));

    private static SourceSelection sale(CounterCustomerRef customer, BenefitChoice benefit) {
        return new SourceSelection(SourceSelection.STORE_SALE, null, null, customer, null, benefit);
    }

    /** 请求摘要按这份 JSON 算：不带选择时一个字都不多，升级前后的重放才对得上 */
    @Test
    void absentChoiceLeavesTheRequestJsonUntouched() {
        String json = JsonMapper.builder().build().writeValueAsString(
                new SourceSelection(SourceSelection.STORE_SALE, null, null, MEMBER));
        assertThat(json).doesNotContain("benefit", "manual", "expectedTotalMinor", "discounted");
    }

    @Test
    void couponNeedsAMemberButActivitiesDoNot() {
        assertThat(sale(GUEST, new BenefitChoice("AUTO", null, null)).benefit()).isNotNull();
        assertThat(sale(MEMBER, new BenefitChoice(null, null, "CP-1")).benefit().couponNo()).isEqualTo("CP-1");
        assertThatThrownBy(() -> sale(GUEST, new BenefitChoice(null, null, "CP-1")))
                .isInstanceOf(BizException.class);
    }

    @Test
    void repriceRoundTripsAndNeedsAReason() {
        var mapper = JsonMapper.builder().build();
        var source = new SourceSelection(SourceSelection.STORE_SALE, null, null, GUEST, null, null,
                new Reprice("PERCENT", null, 9000, "熟客"), 900L);
        assertThat(mapper.readValue(mapper.writeValueAsString(source), SourceSelection.class)).isEqualTo(source);
        assertThatThrownBy(() -> new Reprice("AMOUNT", 100L, null, "")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new Reprice("AMOUNT", 0L, null, "熟客")).isInstanceOf(BizException.class);
    }

    @Test
    void malformedChoicesAreRefused() {
        assertThatThrownBy(() -> new BenefitChoice("BEST", null, null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new BenefitChoice(null, List.of(" "), null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new BenefitChoice(null, null, "C".repeat(33))).isInstanceOf(BizException.class);
    }
}
