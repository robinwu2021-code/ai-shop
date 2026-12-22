package ai.neargo.shop.promotion.dto;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.promotion.dto.BrandCouponModels.SourceSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 2026-12-22 前存的品牌券：条款里带固定的类型和状态，币种写死 CNY。 */
class BrandCouponSnapshotCompatibilityTest {

    @Test
    @DisplayName("旧品牌券读得出来，币种保持原样，再存回去不丢字段")
    void legacyCnySourceIsStillReadable() {
        var json = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var snapshot = json.readValue("""
                {"coupon":{"name":"旧券","type":"cashCoupon","status":"draft","storeIds":["S1"],"currency":"CNY",
                 "currencyScale":2,"faceValueMinor":500,"thresholdMinor":1000,"validDays":30,"limit":100,"perPerson":1},
                 "definition":null,
                 "stores":[{"storeNo":"S1","entityNo":"E1","storeRevision":0,"bindingNo":"B","bindingRevision":0,
                            "market":"CN"}]}
                """, SourceSnapshot.class);

        assertThat(snapshot.coupon().currency()).isEqualTo("CNY");
        assertThat(snapshot.coupon().currencyScale()).isEqualTo(2);
        assertThat(snapshot.coupon().faceValueMinor()).isEqualTo(500L);
        assertThat(json.readValue(json.writeValueAsString(snapshot), SourceSnapshot.class)).isEqualTo(snapshot);
    }
}
