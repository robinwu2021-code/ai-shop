package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 交易域取优惠、占优惠、放回，只经 {@link OrderBenefitPort}（TDD-试算与报价统一 §5.2、§6.4）。
 *
 * <p>几个活动与券谁先谁后、能不能一起用，是会员营销的规则。交易域再直接调下面这些方法，就又会在这边排一遍，
 * 线上、柜台、行业各算各的。
 */
@DisplayName("架构 · 交易域只经 OrderBenefitPort 取优惠")
class OrderBenefitPortGuardTest {

    /** 被它替换掉的方法；{@code PosActivityPort} 整个都是 */
    private static final Map<Class<?>, Set<String>> REPLACED = Map.of(
            CampaignPort.class, Set.of("autoDiscount", "candidates", "giftRules", "commit", "commitItemBenefits", "flashOffers"),
            CouponPort.class, Set.of("allocate", "markUsed", "release"));

    /**
     * 还没换过来的，只减不增：换掉一处就在这里改小。都是线上单：下单与取消在 {@code OrderServiceImpl}，
     * 另外三处是退款后按合并付款单退券（只有线上单有合并付款单）。等第 5 步一起换。
     */
    private static final Map<String, Integer> OWED = Map.ofEntries(
            Map.entry("OrderServiceImpl CampaignPort#autoDiscount", 1),
            Map.entry("OrderServiceImpl CampaignPort#candidates", 1),
            Map.entry("OrderServiceImpl CampaignPort#commit", 1),
            Map.entry("OrderServiceImpl CampaignPort#commitItemBenefits", 1),
            Map.entry("OrderServiceImpl CampaignPort#giftRules", 1),
            Map.entry("OrderServiceImpl CouponPort#allocate", 2),
            Map.entry("OrderServiceImpl CouponPort#markUsed", 1),
            Map.entry("OrderServiceImpl CouponPort#release", 2),
            Map.entry("AfterSaleResourceReturn CouponPort#release", 1),
            Map.entry("AfterSaleServiceImpl CouponPort#release", 1),
            Map.entry("RefundObligationServiceImpl CouponPort#release", 1));

    @Test
    @DisplayName("★★ 直接调旧方法的地方只减不增；柜台与行业门店单一处都没有")
    void tradeAsksOnlyThroughOneDoor() {
        JavaClasses trade = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo.shop.trade");
        var found = new TreeMap<String, Integer>();
        int asks = 0;
        for (var from : trade) {
            for (JavaAccess<?> access : from.getAccessesFromSelf()) {
                var owner = access.getTargetOwner();
                if (owner.isEquivalentTo(OrderBenefitPort.class)) asks++;
                boolean replaced = owner.isEquivalentTo(PosActivityPort.class) || REPLACED.entrySet().stream()
                        .anyMatch(e -> owner.isEquivalentTo(e.getKey()) && e.getValue().contains(access.getName()));
                if (replaced) found.merge(outer(from.getName()) + " " + owner.getSimpleName() + "#" + access.getName(), 1,
                        Integer::sum);
            }
        }
        assertThat(asks).as("一处都没扫到 OrderBenefitPort，包名改了就跟着改").isPositive();
        assertThat(found).as("取优惠、占用、放回请走 OrderBenefitPort").isEqualTo(new TreeMap<>(OWED));
    }

    private static String outer(String name) {
        String simple = name.substring(name.lastIndexOf('.') + 1);
        return simple.contains("$") ? simple.substring(0, simple.indexOf('$')) : simple;
    }
}
