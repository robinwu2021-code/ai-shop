package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.CancelDiningOrderReq;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.foodclient.RemoteDiningOrderService;
import ai.neargo.shop.food.spi.DiningOrderInternalApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import jakarta.validation.Validation;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;

/** Typed standalone transport must preserve original buyer/employee scope and reject mismatched receipts. */
class StaffOrderTransportTest {
    private static final CreateStaffDiningOrderReq REQUEST = new CreateStaffDiningOrderReq(
            "BUYER", "CART", 3, "QUOTE", "a".repeat(64), "POSTPAY");
    private static DiningOrderBatchVO receipt(String store) {
        return new DiningOrderBatchVO("BATCH", store, null, "CART", 3, "QUOTE", "ACCEPTED", "POSTPAY",
                LocalDate.of(2026, 10, 24), "ORDER", "SUB", "WAIT_PAY", "CNY", 100L, 0);
    }
    @Test void remoteStaffPlacementPreservesIdentityAndOriginalIdempotencyKey() {
        var api = mock(DiningOrderInternalApi.class);
        when(api.staffPlace(any())).thenReturn(receipt("STORE"));
        var result = new RemoteDiningOrderService(api).staffPlace("ENTITY", "STORE", "STAFF", REQUEST, "ORIGINAL");
        assertThat(result.batchNo()).isEqualTo("BATCH");
        assertThat(result.coreStatus()).isEqualTo("WAIT_PAY");
        verify(api).staffPlace(new DiningOrderInternalApi.StaffPlace(
                "ENTITY", "STORE", "STAFF", REQUEST, "ORIGINAL", DiningPlaceAuthority.NONE));
        var granted = new DiningPlaceAuthority(false, "G1", "CLERK");
        new RemoteDiningOrderService(api).staffPlace("ENTITY", "STORE", "STAFF", REQUEST, "GRANTED", granted);
        verify(api).staffPlace(new DiningOrderInternalApi.StaffPlace(
                "ENTITY", "STORE", "STAFF", REQUEST, "GRANTED", granted));
    }
    @Test void remoteStaffPlacementRejectsReceiptFromAnotherStore() {
        var api = mock(DiningOrderInternalApi.class);
        when(api.staffPlace(any())).thenReturn(receipt("OTHER"));
        assertThatThrownBy(() -> new RemoteDiningOrderService(api)
                .staffPlace("ENTITY", "STORE", "STAFF", REQUEST, "ORIGINAL"))
                .isInstanceOf(BizException.class);
    }
    /** 没权限、授权单失效、折后不足 1 元：店员要看得出原因，不能都变成「服务出错」 */
    @Test void remoteRefusalsKeepTheirReason() {
        var api = mock(DiningOrderInternalApi.class);
        for (var code : new ErrorCode[]{ErrorCode.BIZ_ROLE_FORBIDDEN, ErrorCode.MANAGER_GRANT_INVALID,
                ErrorCode.STORE_ORDER_TOTAL_INVALID, ErrorCode.MEMBER_ACCOUNT_REQUIRED}) {
            doThrow(new ServiceCallException(CallOutcome.values()[0], "food", 409, "refused", null, code.name(), null))
                    .when(api).staffPlace(any());
            assertThatThrownBy(() -> new RemoteDiningOrderService(api)
                    .staffPlace("ENTITY", "STORE", "STAFF", REQUEST, "ORIGINAL"))
                    .isInstanceOfSatisfying(BizException.class, refused -> {
                        assertThat(refused.errorCode()).isEqualTo(code);
                        if (code == ErrorCode.BIZ_ROLE_FORBIDDEN)
                            assertThat(refused.args()).containsExactly(BizPerms.labelOf(BizPerms.ORDER_REPRICE));
                    });
        }
    }
    @Test void pendingCancellationTransportPreservesActualActorAndOriginalKey() {
        var api = mock(DiningOrderInternalApi.class);
        var request = new CancelDiningOrderReq(7L, "guest withdrew");
        when(api.staffCancel(any())).thenReturn(receipt("STORE"));
        assertThat(new RemoteDiningOrderService(api).staffCancel(
                "ENTITY", "STORE", "SUPERVISOR", "BATCH", request, "ORIGINAL").batchNo()).isEqualTo("BATCH");
        verify(api).staffCancel(new DiningOrderInternalApi.StaffCancel(
                "ENTITY", "STORE", "SUPERVISOR", "BATCH", request, "ORIGINAL"));
        when(api.staffCancel(any())).thenReturn(receipt("OTHER"));
        assertThatThrownBy(() -> new RemoteDiningOrderService(api).staffCancel(
                "ENTITY", "STORE", "SUPERVISOR", "BATCH", request, "ORIGINAL")).isInstanceOf(BizException.class);
    }
    @Test void cancellationJsonCannotCoerceVersionsOrInjectAuthorityOrMoney() {
        var json = JsonMapper.builder().build();
        assertThat(json.readValue("{\"version\":0,\"reason\":\"withdraw\"}", CancelDiningOrderReq.class))
                .isEqualTo(new CancelDiningOrderReq(0L, "withdraw"));
        for (String value : new String[]{"0.5", "\"0\"", "true", "9223372036854775808"}) {
            assertThatThrownBy(() -> json.readValue("{\"version\":" + value + ",\"reason\":\"withdraw\"}",
                    CancelDiningOrderReq.class)).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> json.readValue("{\"version\":0,\"reason\":\"withdraw\",\"actorNo\":\"FORGED\"}",
                CancelDiningOrderReq.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void staffBodyCannotInjectMerchantEmployeeOrFinancialResult() {
        var json = JsonMapper.builder().build();
        String original = json.writeValueAsString(REQUEST);
        assertThat(json.readValue(original, CreateStaffDiningOrderReq.class)).isEqualTo(REQUEST);
        assertThatThrownBy(() -> json.readValue(original.replace("\"buyerNo\":\"BUYER\"", "\"buyerNo\":123"),
                CreateStaffDiningOrderReq.class)).isInstanceOf(RuntimeException.class);
        for (String field : new String[]{"entityNo", "operatorNo", "actorNo", "paidAt", "amountMinor"}) {
            String forged = original.substring(0, original.length() - 1) + ",\"" + field + "\":\"FORGED\"}";
            assertThatThrownBy(() -> json.readValue(forged, CreateStaffDiningOrderReq.class))
                    .isInstanceOf(RuntimeException.class);
        }
    }
    /** 整单备注最多 200 字、不能换行；两个入口同一套规则，空白当没填。 */
    @Test void orderNoteIsBoundedAndAbsentWhenBlank() {
        assertThat(noted("  ")).isEqualTo(REQUEST);
        assertThat(JsonMapper.builder().build().writeValueAsString(noted(" "))).doesNotContain("note");
        assertThat(noted("赶时间").order().note()).isEqualTo("赶时间");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(noted("字".repeat(200)))).isEmpty();
            for (String bad : new String[]{"字".repeat(201), "赶时间\n少辣"}) {
                assertThat(validator.validate(noted(bad))).hasSize(1);
                assertThat(validator.validate(noted(bad).order())).hasSize(1);
            }
        }
    }
    private static CreateStaffDiningOrderReq noted(String note) {
        return new CreateStaffDiningOrderReq("BUYER", "CART", 3, "QUOTE", "a".repeat(64), "POSTPAY", null, null, note);
    }
}
