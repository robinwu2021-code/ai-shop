package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry.Use;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** 来源准入只有这一处判断（TDD-零售行业端口放开）。 */
class IndustrySourceRegistryTest {
    /** 餐饮插件还没自己声明，准入范围必须与放开之前写死的一模一样 */
    @Test
    void foodKeepsExactlyTheScopeThatUsedToBeHardCoded() {
        var registry = IndustrySourceFixture.registry();
        assertThat(admitted(registry, Use.PRICING)).containsExactly("CART", "CHECK");
        assertThat(admitted(registry, Use.ORDER)).containsExactly("CART");
        assertThat(admitted(registry, Use.AMENDMENT)).containsExactly("CART");
        assertThat(admitted(registry, Use.FULFILLMENT)).containsExactly("CART", "CHANNEL_ORDER");
        assertThat(registry.find("FOOD")).hasValueSatisfying(d -> {
            assertThat(d.industryCode()).isEqualTo("FOOD");
            assertThat(d.primaryPricingType()).isEqualTo("CART");
            assertThat(d.fulfillments()).containsExactlyInAnyOrder(
                    Fulfillments.STORE_PICKUP, Fulfillments.DINE_IN, Fulfillments.MERCHANT_DELIVERY);
            assertThat(d.prepaidConcession()).isFalse();
            assertThat(d.ownsSaleLimit()).isTrue();
            assertThat(d.stockUnsupported()).isEqualTo(ErrorCode.FOOD_DISH_STOCK_UNSUPPORTED);
        });
    }

    @Test
    void anIndustryIsAdmittedOnlyAsFarAsItDeclares() {
        var registry = IndustrySourceFixture.registry(IndustrySourceFixture.DEMO);
        for (var use : Use.values()) {
            assertThat(registry.admits(use, IndustrySourceFixture.DEMO_SOURCE)).as(use.name()).isTrue();
            assertThat(registry.admits(use, source("BEAUTY", "CART"))).as(use.name()).isFalse();
            assertThat(registry.admits(use, source("OTHER", "WORK_ORDER"))).as(use.name()).isFalse();
            assertThat(registry.admits(use, null)).as(use.name()).isFalse();
        }
    }

    /** 实现了端口但没有声明的来源（声明默认为空）仍然拒绝 */
    @Test
    void aRegisteredPortWithoutADeclarationIsRejected() {
        var registry = IndustrySourceFixture.registryOfPortWithoutDeclaration("SILENT");
        assertThat(registry.find("SILENT")).isEmpty();
        assertThat(registry.admits(Use.PRICING, source("SILENT", "WORK_ORDER"))).isFalse();
    }

    @Test
    void anOwnDeclarationReplacesTheTransitionalOneAndDuplicatesAreRejected() {
        var own = new IndustrySourceDeclaration("FOOD", "FOOD", List.of("CART"), Set.of("CART"), Set.of(), Set.of(),
                Set.of(Fulfillments.DINE_IN), false);
        assertThat(IndustrySourceFixture.registry(own).find("FOOD")).contains(own);
        var twice = IndustrySourceFixture.registry(IndustrySourceFixture.DEMO, IndustrySourceFixture.DEMO);
        assertThat(twice.admits(Use.PRICING, IndustrySourceFixture.DEMO_SOURCE)).isFalse();
    }

    /** 建单把来源系统写进 caller：没进取值字典的行业能试算，但在建单入口就拒绝，不等落库报错 */
    @Test
    void anIndustryMissingFromTheCallerDictionaryCannotPlaceOrders() {
        var fresh = new IndustrySourceDeclaration("FRESH", "FRESH", List.of("JOB"), Set.of("JOB"), Set.of(), Set.of(),
                Set.of(Fulfillments.STORE_VERIFY), false);
        var registry = IndustrySourceFixture.registry(fresh);
        assertThat(registry.admits(Use.PRICING, source("FRESH", "JOB"))).isTrue();
        assertThat(registry.admits(Use.ORDER, source("FRESH", "JOB"))).isFalse();
    }

    @Test
    void industryCodesResolveBackToTheirSource() {
        var registry = IndustrySourceFixture.registry(IndustrySourceFixture.DEMO);
        assertThat(registry.byIndustry("DEMO_SERVICE")).contains(IndustrySourceFixture.DEMO);
        assertThat(registry.byIndustry("BEAUTY")).isEmpty();
        assertThat(registry.byIndustry("RETAIL")).isEmpty();
        assertThat(List.of("FOOD", "RETAIL", "BEAUTY_SERVICE", "DEMO_SERVICE")).allMatch(registry::knownIndustry);
        assertThat(registry.knownIndustry("OTHER")).isFalse();
    }

    @Test
    void aDeclarationThatContradictsItselfCannotBeBuilt() {
        assertThatThrownBy(() -> new IndustrySourceDeclaration("BEAUTY", "BEAUTY", List.of("A"), Set.of("B"), Set.of(),
                Set.of(), Set.of(), false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IndustrySourceDeclaration("BEAUTY", "BEAUTY", List.of("A"), Set.of("A"), Set.of(),
                Set.of(), Set.of("DRONE"), false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IndustrySourceDeclaration("LONGER_THAN_CALLER", "BEAUTY", List.of("A"), Set.of(),
                Set.of(), Set.of(), Set.of(), false)).isInstanceOf(IllegalArgumentException.class);
    }

    private static List<String> admitted(IndustrySourceRegistry registry, Use use) {
        return List.of("CART", "CHECK", "CHANNEL_ORDER", "ORDER", "WORK_ORDER").stream()
                .filter(type -> registry.admits(use, source("FOOD", type))).toList();
    }

    private static PricingSourceRef source(String system, String type) {
        return new PricingSourceRef(system, type, "N", 1, null, null);
    }
}
