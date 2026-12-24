package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;

class BrandMarketingHttpContractTest {

    private final ManagementAccess access = mock(ManagementAccess.class);
    private final BrandMarketingApplicationService service = mock(BrandMarketingApplicationService.class);
    private final BizBrandMarketingController controller = new BizBrandMarketingController(access, service);
    private final BizBrandCouponController coupons = new BizBrandCouponController(access, service);
    private final BizBrandCostController costs = new BizBrandCostController(access, service);

    @Test
    void readsUseTheAuthenticatedAccountAndNeverExecuteACommand() {
        var actor = new Actor("MAIN", "MCH:A1");
        when(access.actor()).thenReturn(actor);
        controller.context("M1", "B1");
        controller.activities("M1", "B1");
        coupons.coupons("M1", "B1");
        coupons.couponIssues("M1", "B1");
        costs.costRules("M1", "B1");
        costs.costStatements("M1", "B1");
        controller.result("M1", "B1", "original");
        verify(service).context(actor, "M1", "B1");
        for (String kind : List.of("activities", "coupons", "coupon-issues", "cost-rules", "cost-statements")) {
            verify(service).list(actor, "M1", "B1", kind);
        }
        verify(service).result(actor, "M1", "B1", "original");
        verifyNoMoreInteractions(service);
    }

    @Test
    @DisplayName("一个动作一个固定地址；地址里没有编号；每个写操作都收防重键")
    void oneFixedAddressPerAction() {
        var methods = Stream.of(BizBrandMarketingController.class, BizBrandCouponController.class, BizBrandCostController.class)
                .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
                .filter(method -> !method.isSynthetic()).toList();
        var writes = methods.stream().filter(method -> method.isAnnotationPresent(PostMapping.class)).toList();
        assertThat(writes).hasSize(BrandMarketingAction.values().length).allSatisfy(method ->
                assertThat(Arrays.stream(method.getParameters())
                        .filter(parameter -> parameter.isAnnotationPresent(RequestHeader.class))
                        .map(parameter -> parameter.getAnnotation(RequestHeader.class)))
                        .singleElement().satisfies(header -> {
                            assertThat(header.value()).isEqualTo("Idempotency-Key");
                            assertThat(header.required()).isTrue();
                        }));
        assertThat(writes.stream().map(method -> method.getAnnotation(PostMapping.class).value()[0]))
                .doesNotHaveDuplicates().doesNotContain("/commands");
        assertThat(methods).allSatisfy(method -> assertThat(Arrays.stream(method.getParameters()))
                .noneMatch(parameter -> parameter.isAnnotationPresent(PathVariable.class)));
        assertThat(methods.stream().filter(method -> method.isAnnotationPresent(GetMapping.class))).hasSize(7);
    }
}
