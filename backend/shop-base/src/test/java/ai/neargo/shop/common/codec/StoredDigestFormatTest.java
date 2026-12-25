package ai.neargo.shop.common.codec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.scope.FoodScopeCredentials;
import ai.neargo.shop.geo.GeoPolygon;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.entitlement.SourceRef;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** 各业务自己的外层格式：长度前缀、空值标记、分隔符、截断。期望值取自改用公共摘要之前的真实输出。 */
class StoredDigestFormatTest {

    private static final String ZH = "中文门店·珍珠奶茶";
    private static final String LONG = "店a\n".repeat(4000);

    @Test
    void multiFieldFingerprint() {
        assertThat(IdempotencyScope.requestHash("a", ZH, "", LONG))
                .isEqualTo("5dd7bbf3c85a52e576fc9d306f60d095a692a6e423886d0e13e3e203fe633277");
        assertThat(IdempotencyScope.requestHash()).isEqualTo(Digests.sha256Hex(""));
        assertThatThrownBy(() -> IdempotencyScope.requestHash("a", null)).isInstanceOf(BizException.class);
    }

    @Test
    void sourceRefMarksMissingFields() {
        var full = new SourceRef("CORE", "ORDER", ZH, "L1", 2, 3, 7L);
        assertThat(full.grantKey()).isEqualTo("9bfa01e20bf10bf20b6d8a43c743bb7086130979a05d70a81e481d1ee20474a3");
        assertThat(full.useIntentKey()).isEqualTo("84fc696ff27fc02ee9e933842a81897863f94f48f201f778ade5bffa8319580a");
        var bare = new SourceRef("CORE", "SERVICE_USE", "n", null, null, null, 0L);
        assertThat(bare.settledKey()).isEqualTo("06e77c828641fa393ecf7e408b1f452549f68c11b4f0de1b2f54721b2e1f445e");
    }

    @Test
    void materialDefinition() {
        assertThat(MaterialCatalogFacts.definitionHash("I1", "E1", ZH, "kg", 1, "OWN"))
                .isEqualTo("457998ecbab4fc90fea6eb3a52b4329c1146ff8def4f80180091cae7b2e7c3fe");
    }

    @Test
    void foodScopeRequest() {
        assertThat(FoodScopeCredentials.digest("POST", "/a?b=" + ZH, LONG.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("1d86b30cfad5be1a05681d80d56ae38ae1f3d800b57415c7790fd62e9f93062a");
        assertThat(FoodScopeCredentials.digest("GET", "/a", null))
                .isEqualTo("8ee3517343ac1e6e5f3715bf29dc9b7a7fe1ee19a713784b34dc5cef6a1c0a97");
    }

    @Test
    void polygonFingerprintIsTheFirstThirtyTwoDigits() {
        var polygon = GeoPolygon.parse("[[121500000,25000000],[121600000,25000000],[121600000,25100000],[121500000,25100000]]", 100);
        assertThat(polygon.fingerprint()).isEqualTo("a148cbdd7873a26778a7f94516fffb51");
    }
}
