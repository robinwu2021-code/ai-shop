package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.GenerateStatement;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PauseActivity;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishActivity;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.SaveRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.StatementRevision;
import ai.neargo.shop.promotion.BrandOrderActivityInput;
import ai.neargo.shop.promotion.dto.BrandCouponModels.IssueCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PauseCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PreviewAudience;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PublishCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.SaveCoupon;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import tools.jackson.databind.ObjectMapper;

/** 真实 MVC 绑定：每个地址绑到自己的动作和入参类型，坏入参到不了业务服务。 */
class BrandMarketingCommandBindingTest {
    private static final Actor ACTOR = new Actor("MAIN", "USER:U1");
    private static final String PREFIX = "/biz/brand-marketing/";
    private static final Instant THROUGH = Instant.parse("2026-01-01T00:00:00Z");

    static Stream<Arguments> endpoints() {
        var statement = Map.<String, Object>of("entityNo", "E1", "statementId", "PCS1", "statementRevision", 0);
        return Stream.of(
                Arguments.of("activity/update", BrandMarketingAction.SAVE_ACTIVITY, activity(),
                        new BrandOrderActivityInput("满减", List.of("S1"), 500L, 1000L,
                                Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"),
                                null, null, null, null, null, null, null)),
                Arguments.of("activity/publish", BrandMarketingAction.PUBLISH_ACTIVITY,
                        Map.of("activityId", "A1", "activityRevision", 0, "costRuleVersionNo", "R1"),
                        new PublishActivity("A1", 0L, "R1")),
                Arguments.of("activity/pause", BrandMarketingAction.PAUSE_ACTIVITY,
                        Map.of("activityId", "A1", "activityRevision", 2), new PauseActivity("A1", 2L)),
                Arguments.of("coupon/create", BrandMarketingAction.SAVE_COUPON, coupon(),
                        new SaveCoupon("现金券", List.of("S1"), 500L, 1000L, 30, 100L, 1)),
                Arguments.of("coupon/publish", BrandMarketingAction.PUBLISH_COUPON,
                        Map.of("couponId", "C1", "couponRevision", 0, "costRuleVersionNo", "R1"),
                        new PublishCoupon("C1", 0L, "R1")),
                Arguments.of("coupon/pause", BrandMarketingAction.PAUSE_COUPON,
                        Map.of("couponId", "C1", "couponRevision", 1), new PauseCoupon("C1", 1L)),
                Arguments.of("coupon-issue/preview", BrandMarketingAction.PREVIEW_AUDIENCE,
                        Map.of("couponId", "C1", "audience", "ALL"), new PreviewAudience("C1", "ALL")),
                Arguments.of("coupon-issue/create", BrandMarketingAction.ISSUE_COUPON,
                        Map.of("couponId", "C1", "audience", "ALL", "previewToken", "SN1"),
                        new IssueCoupon("C1", "ALL", "SN1")),
                Arguments.of("cost-rule/create", BrandMarketingAction.SAVE_RULE,
                        Map.of("name", "规则", "headquartersBasisPoints", 6000, "storeBasisPoints", 4000),
                        new SaveRule("规则", 6000, 4000)),
                Arguments.of("cost-rule/publish", BrandMarketingAction.PUBLISH_RULE,
                        Map.of("ruleId", "R1", "ruleRevision", 0), new PublishRule("R1", 0L)),
                Arguments.of("cost-statement/generate", BrandMarketingAction.GENERATE_STATEMENT,
                        Map.of("entityNo", "E1", "throughAt", THROUGH.toString()),
                        new GenerateStatement("E1", null, THROUGH)),
                Arguments.of("cost-statement/confirm", BrandMarketingAction.CONFIRM_STATEMENT, statement,
                        new StatementRevision("E1", "PCS1", 0L)),
                Arguments.of("cost-statement/cancel", BrandMarketingAction.VOID_STATEMENT, statement,
                        new StatementRevision("E1", "PCS1", 0L)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    void everyAddressRunsItsOwnActionWithTypedInput(String path, BrandMarketingAction action,
                                                    Map<String, Object> payload, Object bound) throws Exception {
        try (var f = new Fixture()) {
            when(f.service.execute(ACTOR, "M1", "B1", action, bound, "7", "original"))
                    .thenReturn(Map.of("success", true));
            f.valid(path, payload);
            verify(f.service).execute(ACTOR, "M1", "B1", action, bound, "7", "original");
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    void everyWriteRequiresTheIdempotencyKeyAndScope(String path, BrandMarketingAction action,
                                                     Map<String, Object> payload, Object bound) throws Exception {
        try (var f = new Fixture()) {
            var withoutKey = f.mvc.perform(post(PREFIX + path).contentType("application/json")
                    .content(f.body(payload))).andReturn();
            assertThat(withoutKey.getResolvedException()).isInstanceOf(MissingRequestHeaderException.class);
            var withoutBrand = f.mvc.perform(post(PREFIX + path).header("Idempotency-Key", "original")
                    .contentType("application/json").content(f.json.writeValueAsString(
                            Map.of("managementNo", "M1", "expectedRevision", "7", "payload", payload)))).andReturn();
            assertThat(withoutBrand.getResolvedException()).isInstanceOf(MethodArgumentNotValidException.class);
            verifyNoInteractions(f.service);
        }
    }

    @Test
    void malformedAmountsDatesAndOverflowNeverReachTheBusinessService() throws Exception {
        try (var f = new Fixture()) {
            f.invalid("activity/update", with(activity(), "amountMinor", "abc"));
            f.invalid("activity/update", with(activity(), "startsAt", "not-an-instant"));
            f.invalid("coupon/create", with(coupon(), "faceValueMinor", "abc"));
            f.invalid("cost-statement/generate", Map.of("entityNo", "E1", "throughAt", "invalid"));
            f.invalid("cost-statement/generate", Map.of("entityNo", "E1", "currency", "cny",
                    "throughAt", THROUGH.toString()));
            f.invalid("cost-rule/create", Map.of("name", "规则", "headquartersBasisPoints", Long.MAX_VALUE,
                    "storeBasisPoints", 0));
            verifyNoInteractions(f.service, f.access);
        }
    }

    @Test
    void beanValidationRejectsMissingAndOutOfRangeFields() throws Exception {
        try (var f = new Fixture()) {
            f.invalid("coupon/create", with(coupon(), "name", ""));
            f.invalid("cost-rule/create", Map.of("name", "规则", "headquartersBasisPoints", 10001,
                    "storeBasisPoints", 0));
            f.invalid("cost-rule/create", Map.of("name", "规则", "headquartersBasisPoints", 4000,
                    "storeBasisPoints", 4000));
            f.invalid("coupon/publish", Map.of("couponId", "C1", "couponRevision", -1, "costRuleVersionNo", "R1"));
            f.invalid("coupon-issue/create", Map.of("couponId", "C1", "audience", "ALL"));
            verifyNoInteractions(f.service, f.access);
        }
    }

    @Test
    @DisplayName("币种、出资主体不由端上决定：传了也不进业务入参")
    void currencyAndIdentityCannotBeSupplied() throws Exception {
        try (var f = new Fixture()) {
            when(f.service.execute(eq(ACTOR), eq("M1"), eq("B1"), eq(BrandMarketingAction.SAVE_COUPON),
                    any(SaveCoupon.class), eq("7"), eq("original"))).thenReturn(Map.of("success", true));
            f.valid("coupon/create", with(with(coupon(), "issuerEntityNo", "OTHER"), "currency", "CNY"));
            for (Class<?> input : List.of(SaveCoupon.class, BrandOrderActivityInput.class, SaveRule.class)) {
                assertThat(Arrays.stream(input.getRecordComponents()).map(RecordComponent::getName))
                        .doesNotContain("currency", "currencyScale", "issuerEntityNo", "entityNo", "actorNo");
            }
        }
    }

    @Test
    void serverIllegalArgumentStillReturnsInternalErrorAfterSuccessfulBinding() throws Exception {
        try (var f = new Fixture()) {
            when(f.service.execute(any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new IllegalArgumentException("Internal processing defect"));
            f.mvc.perform(post(PREFIX + "cost-statement/generate").header("Idempotency-Key", "original")
                    .contentType("application/json").content(f.body(Map.of("entityNo", "E1", "currency", "CNY",
                            "throughAt", THROUGH.toString()))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(10500));
            verify(f.service).execute(ACTOR, "M1", "B1", BrandMarketingAction.GENERATE_STATEMENT,
                    new GenerateStatement("E1", "CNY", THROUGH), "7", "original");
        }
    }

    private static Map<String, Object> activity() {
        var input = new LinkedHashMap<String, Object>();
        input.put("name", "满减");
        input.put("storeIds", List.of("S1"));
        input.put("amountMinor", 500);
        input.put("thresholdMinor", 1000);
        input.put("startsAt", "2026-11-01T00:00:00Z");
        input.put("endsAt", "2026-12-01T00:00:00Z");
        return input;
    }

    private static Map<String, Object> coupon() {
        var input = new LinkedHashMap<String, Object>();
        input.put("name", "现金券");
        input.put("storeIds", List.of("S1"));
        input.put("faceValueMinor", 500);
        input.put("thresholdMinor", 1000);
        input.put("validDays", 30);
        input.put("limit", 100);
        input.put("perPerson", 1);
        return input;
    }

    private static Map<String, Object> with(Map<String, Object> input, String field, Object value) {
        var changed = new LinkedHashMap<>(input);
        changed.put(field, value);
        return changed;
    }

    private static final class Fixture implements AutoCloseable {
        private final ManagementAccess access = mock(ManagementAccess.class);
        private final BrandMarketingApplicationService service = mock(BrandMarketingApplicationService.class);
        private final LocalValidatorFactoryBean validation = new LocalValidatorFactoryBean();
        private final ObjectMapper json = new ObjectMapper();
        private final MockMvc mvc;

        private Fixture() {
            when(access.actor()).thenReturn(ACTOR);
            validation.afterPropertiesSet();
            mvc = MockMvcBuilders.standaloneSetup(new BizBrandMarketingController(access, service),
                            new BizBrandCouponController(access, service), new BizBrandCostController(access, service))
                    .setValidator(validation).setControllerAdvice(new GlobalExceptionHandler()).build();
        }

        private String body(Map<String, Object> payload) {
            return json.writeValueAsString(Map.of("managementNo", "M1", "brandNo", "B1", "expectedRevision", "7",
                    "payload", payload));
        }

        private void valid(String path, Map<String, Object> payload) throws Exception {
            mvc.perform(post(PREFIX + path).header("Idempotency-Key", "original").contentType("application/json")
                    .content(body(payload))).andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        }

        private void invalid(String path, Map<String, Object> payload) throws Exception {
            var result = mvc.perform(post(PREFIX + path).header("Idempotency-Key", "original")
                    .contentType("application/json").content(body(payload))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(10400)).andReturn();
            assertThat(result.getResolvedException()).isInstanceOfAny(HttpMessageNotReadableException.class,
                    MethodArgumentNotValidException.class);
        }

        @Override
        public void close() {
            validation.close();
        }
    }
}
