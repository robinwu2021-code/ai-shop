package ai.neargo.shop.food.server.api;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureAdvice;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.food.policy.BusinessReturnFailures;
import ai.neargo.shop.food.policy.TableFailures;
import ai.neargo.shop.food.server.config.FoodInternalSecurityConfiguration;
import ai.neargo.shop.svc.InternalServiceResponses;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * 每个 Controller 对全部错误码的状态与错误码头，都与下面登记的 G1–G17 相同。
 * G1–G17 是换公共异常转换之前从旧处理器逐码核对过的。已标注解的读注解，还留着本地处理器的读处理器。
 */
class FoodFailureStatusParityTest {
    private static final Map<Class<?>, List<Class<?>>> PLAN = Map.ofEntries(
            Map.entry(G1.class, List.of(
                    InternalBundleController.class,
                    InternalBusinessOperationsController.class,
                    InternalBusinessShareController.class,
                    InternalCartController.class,
                    InternalCatalogController.class,
                    InternalConfigRevisionController.class,
                    InternalDiningBatchQueryController.class,
                    InternalDishController.class,
                    InternalKitchenController.class,
                    InternalKitchenReturnController.class,
                    InternalMenuChannelBindingController.class,
                    InternalMenuController.class,
                    InternalModifierController.class,
                    InternalOptionGroupController.class,
                    InternalRecipeController.class,
                    InternalSalesRestrictionController.class,
                    InternalServiceCalendarController.class,
                    InternalStationController.class,
                    InternalStoreCalendarSourceController.class,
                    InternalStoreOperationPolicyController.class,
                    InternalTableAreaController.class,
                    InternalTableOperationController.class)),
            Map.entry(G2.class, List.of(
                    InternalDiningReturnController.class,
                    InternalDiningTenderController.class,
                    InternalMenuCatalogPriceController.class,
                    InternalPricingSourceController.class)),
            Map.entry(G3.class, List.of(
                    InternalQueueController.class,
                    InternalReservationController.class,
                    InternalTableSharingController.class)),
            Map.entry(G4.class, List.of(
                    InternalBusinessReturnApprovalController.class,
                    InternalBusinessReturnController.class)),
            Map.entry(G5.class, List.of(
                    InternalCheckGiftController.class,
                    InternalCheckRegroupController.class)),
            Map.entry(G6.class, List.of(
                    InternalDiningTransactionRecoveryController.class,
                    InternalFoodMaintenanceController.class)),
            Map.entry(G7.class, List.of(
                    InternalBusinessCloseController.class)),
            Map.entry(G8.class, List.of(
                    InternalCheckController.class)),
            Map.entry(G9.class, List.of(
                    InternalDiningCheckoutController.class)),
            Map.entry(G10.class, List.of(
                    InternalDiningOrderController.class)),
            Map.entry(G11.class, List.of(
                    InternalDiningPickupVerificationController.class)),
            Map.entry(G12.class, List.of(
                    InternalDiningPricingController.class)),
            Map.entry(G13.class, List.of(
                    InternalDiningSessionController.class)),
            Map.entry(G14.class, List.of(
                    InternalProductionConsumptionController.class)),
            Map.entry(G15.class, List.of(
                    InternalServiceEntitlementController.class)),
            Map.entry(G16.class, List.of(
                    InternalTableController.class)),
            Map.entry(G17.class, List.of(
                    InternalUnpaidPickupController.class)));

    /** 状态码在注解上，还原在商城那侧的对照表里，两处要一起改 */
    @Test
    void theHostSideReadsBackTheSameCodes() {
        for (var code : ErrorCode.values()) {
            assertThat(status(InternalTableController.class, code)).as("桌台 " + code)
                    .isEqualTo(TableFailures.status(code));
            for (var controller : List.of(InternalBusinessReturnController.class,
                    InternalBusinessReturnApprovalController.class))
                assertThat(status(controller, code)).as("退菜 " + code).isEqualTo(BusinessReturnFailures.status(code));
        }
    }

    private static int status(Class<?> controller, ErrorCode code) {
        return InternalFailureAdvice.status(controller.getAnnotation(InternalFailureStatus.class), code);
    }

    @Test
    void everyControllerKeepsItsStatuses() throws Exception {
        int controllers = 0;
        int annotated = 0;
        for (var group : PLAN.entrySet()) {
            var rule = group.getKey().getAnnotation(InternalFailureStatus.class);
            for (var controller : group.getValue()) {
                controllers++;
                var declared = controller.getAnnotation(InternalFailureStatus.class);
                if (declared != null) {
                    annotated++;
                    assertThat(declared.coded()).as(controller.getSimpleName()).isEqualTo(rule.coded());
                    for (ErrorCode code : ErrorCode.values()) {
                        assertThat(InternalFailureAdvice.status(declared, code)).as(controller.getSimpleName() + " " + code)
                                .isEqualTo(InternalFailureAdvice.status(rule, code));
                    }
                    assertThat(controller.getDeclaredMethods()).as("本地处理器会抢在公共的前面")
                            .noneMatch(m -> m.isAnnotationPresent(ExceptionHandler.class));
                    continue;
                }
                var handler = List.of(controller.getDeclaredMethods()).stream()
                        .filter(m -> m.isAnnotationPresent(ExceptionHandler.class)
                                && m.getAnnotation(ExceptionHandler.class).value()[0] == BizException.class)
                        .findFirst().orElseThrow();
                var target = Mockito.mock(controller, Mockito.CALLS_REAL_METHODS);
                for (ErrorCode code : ErrorCode.values()) {
                    var old = (ResponseEntity<?>) handler.invoke(target, BizException.of(code));
                    var where = controller.getSimpleName() + " " + code;
                    assertThat(InternalFailureAdvice.status(rule, code)).as(where)
                            .isEqualTo(old.getStatusCode().value());
                    assertThat(old.getHeaders().getFirst(InternalServiceResponses.ERROR_CODE_HEADER)).as(where)
                            .isEqualTo(rule.coded() ? code.name() : null);
                }
            }
        }
        assertThat(controllers).isEqualTo(46);
        assertThat(annotated).isEqualTo(43);
        // 注解要有人执行：漏了导入，业务拒绝会全部变成 500
        assertThat(FoodInternalSecurityConfiguration.class.getAnnotation(Import.class).value())
                .contains(InternalFailureAdvice.class);
    }

    @InternalFailureStatus(base = Base.BASIC)
    static class G1 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G2 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 409, codes = ErrorCode.FOOD_TABLE_RESERVED)})
    static class G3 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 402, codes = ErrorCode.FOOD_RETURN_REFUND_EXCEEDS),
            @On(status = 406, codes = ErrorCode.FOOD_PORTION_QTY_INVALID),
            @On(status = 422, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED),
            @On(status = 423, codes = ErrorCode.FOOD_RETURN_DIFFERENT_BILLS),
            @On(status = 424, codes = ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE),
            @On(status = 425, codes = ErrorCode.FOOD_RETURN_COMPONENT_SETTLED),
            @On(status = 428, codes = ErrorCode.FOOD_LINE_SPLIT)})
    static class G4 { }

    @InternalFailureStatus(base = Base.BASIC, fallback = 409, coded = true, on = {
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G5 { }

    @InternalFailureStatus(base = Base.BASIC, fallback = 503, on = {
            @On(status = 503, codes = {ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND, ErrorCode.CONFLICT})})
    static class G6 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 412, codes = ErrorCode.FOOD_DAY_CHANGED),
            @On(status = 422, codes = ErrorCode.FOOD_ADJUST_ORDER_MISSING),
            @On(status = 423, codes = ErrorCode.FOOD_DAY_UNRESOLVED),
            @On(status = 424, codes = ErrorCode.FOOD_CARRY_SAME_PERSON),
            @On(status = 425, codes = ErrorCode.FOOD_DAY_NOT_ENDED),
            @On(status = 428, codes = ErrorCode.FOOD_DAY_UNCOLLECTED)})
    static class G7 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 409, codes = {ErrorCode.FOOD_RETURN_PENDING, ErrorCode.FOOD_TABLE_RESERVED})})
    static class G8 { }

    @InternalFailureStatus(base = Base.BASIC, coded = true, on = {
            @On(status = 409, codes = ErrorCode.STORE_ORDER_STATE_INVALID),
            @On(status = 422, codes = ErrorCode.FOOD_TABLE_FEE_INVALID),
            @On(status = 423, codes = ErrorCode.FOOD_RETURN_PENDING),
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G9 { }

    @InternalFailureStatus(base = Base.BASIC, coded = true, on = {
            @On(status = 403, codes = ErrorCode.BIZ_ROLE_FORBIDDEN),
            @On(status = 404, codes = ErrorCode.MEMBER_ACCOUNT_REQUIRED),
            @On(status = 409, codes = {ErrorCode.STORE_ORDER_TOTAL_INVALID, ErrorCode.MANAGER_GRANT_INVALID, ErrorCode.FOOD_TABLE_RESERVED}),
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G10 { }

    @InternalFailureStatus(base = Base.BASIC, coded = true, on = {
            @On(status = 409, codes = ErrorCode.FOOD_PICKUP_UNPAID),
            @On(status = 503, codes = {ErrorCode.PRICING_OWNER_UNSUPPORTED, ErrorCode.PAY_MODE_NOT_SUPPORTED})})
    static class G11 { }

    @InternalFailureStatus(base = Base.BASIC, coded = true, on = {
            @On(status = 404, codes = ErrorCode.MEMBER_ACCOUNT_REQUIRED),
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G12 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 409, codes = ErrorCode.FOOD_TABLE_RESERVED),
            @On(status = 410, codes = ErrorCode.FOOD_TABLE_CODE_INVALID)})
    static class G13 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 422, codes = ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE)})
    static class G14 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 503, codes = {ErrorCode.PRICING_OWNER_UNSUPPORTED, ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE})})
    static class G15 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 421, codes = ErrorCode.FOOD_TABLE_NOT_PREPAID),
            @On(status = 422, codes = {ErrorCode.FOOD_TABLE_TARGET_BUSY, ErrorCode.FOOD_TABLE_RESERVED}),
            @On(status = 423, codes = ErrorCode.FOOD_TABLE_PAYING),
            @On(status = 424, codes = ErrorCode.FOOD_TABLE_TARGET_ORDERING),
            @On(status = 425, codes = ErrorCode.FOOD_TABLE_MOVING)})
    static class G16 { }

    @InternalFailureStatus(base = Base.BASIC, on = {
            @On(status = 423, codes = ErrorCode.FOOD_RETURN_PENDING),
            @On(status = 500, codes = ErrorCode.FORBIDDEN),
            @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
    static class G17 { }
}
