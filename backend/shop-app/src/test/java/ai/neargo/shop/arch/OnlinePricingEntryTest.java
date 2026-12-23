package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 线上单算优惠只有一处，按开关 {@code shop.trade.online-pricing} 取（TDD-试算与报价统一 §6.8）。
 *
 * <p>预览、积分试算、建单里谁绕开它直接调某一种算法，换开关之后顾客看到的价与扣的钱就不是同一个算出来的。
 */
@DisplayName("架构 · 线上单算优惠只有一处")
class OnlinePricingEntryTest {
    private static final String ORDERS = "ai.neargo.shop.trade.service.impl.OrderServiceImpl";

    /** 方法 → 可以调它的 */
    private static final Map<String, Set<String>> CALLERS = Map.of(
            "benefitsOf", Set.of("preview", "quotePoints", "checkoutPricing"),
            "legacyBenefits", Set.of("benefitsOf"),
            // 比对只算不用
            "unifiedBenefits", Set.of("benefitsOf", "compared"),
            "discountsOf", Set.of("legacyBenefits"),
            "offersOf", Set.of("legacyBenefits"),
            "giftQtyOf", Set.of("legacyBenefits"),
            "occupyLegacy", Set.of("doCreate"));

    /** 会员营销的算价与占用 → 线上单里哪个方法调 */
    private static final Map<String, Set<String>> ASKS = Map.of(
            "OrderBenefitPort#evaluateCheckout", Set.of("unifiedBenefits"),
            "OrderBenefitPort#occupyCheckout", Set.of("doCreate"),
            "CampaignPort#autoDiscount", Set.of("discountsOf"),
            "CampaignPort#candidates", Set.of("offersOf"),
            "CampaignPort#giftRules", Set.of("giftQtyOf"),
            "CampaignPort#commit", Set.of("occupyLegacy"),
            "CampaignPort#commitItemBenefits", Set.of("occupyLegacy"),
            "CouponPort#allocate", Set.of("discountsOf", "offersOf"),
            "CouponPort#markUsed", Set.of("occupyLegacy"));

    private static final JavaClasses TRADE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("ai.neargo.shop.trade");

    @Test
    void everyPriceComesThroughTheSwitch() {
        var found = new TreeMap<String, Set<String>>();
        for (var call : TRADE.get(ORDERS).getMethodCallsFromSelf()) {
            if (call.getTargetOwner().getName().equals(ORDERS) && CALLERS.containsKey(call.getName())) {
                found.computeIfAbsent(call.getName(), k -> new TreeSet<>()).add(caller(call.getOrigin()));
            }
        }
        assertThat(found).isEqualTo(new TreeMap<>(CALLERS));
    }

    @Test
    void eachAlgorithmAsksMarketingInOnePlace() {
        var found = new TreeMap<String, Set<String>>();
        for (var from : TRADE) {
            for (var call : from.getMethodCallsFromSelf()) {
                var owner = call.getTargetOwner();
                String key = owner.getSimpleName() + "#" + call.getName();
                boolean port = owner.isEquivalentTo(CampaignPort.class) || owner.isEquivalentTo(CouponPort.class)
                        || owner.isEquivalentTo(OrderBenefitPort.class);
                if (!port || !ASKS.containsKey(key)) continue;
                assertThat(from.getName()).as(key).startsWith(ORDERS);
                found.computeIfAbsent(key, k -> new TreeSet<>()).add(caller(call.getOrigin()));
            }
        }
        assertThat(found).isEqualTo(new TreeMap<>(ASKS));
    }

    /** 写在 lambda 里的算外层方法的 */
    private static String caller(JavaCodeUnit origin) {
        String name = origin.getName();
        return name.startsWith("lambda$") ? name.split("\\$")[1] : name;
    }
}
