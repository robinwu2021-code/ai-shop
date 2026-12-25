package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.server.api.InternalDiningOrderController;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 独立部署时下单被拒的原因：带上错误码名，商城那边才还原得出来（{@code StaffOrderTransportTest}） */
class InternalDiningOrderRefusalTest {
    @ParameterizedTest
    @CsvSource({"BIZ_ROLE_FORBIDDEN,403", "MANAGER_GRANT_INVALID,409", "STORE_ORDER_TOTAL_INVALID,409",
            "MEMBER_ACCOUNT_REQUIRED,404", "BAD_REQUEST,400", "FOOD_TABLE_RESERVED,409", "PRICING_OWNER_UNSUPPORTED,503"})
    void refusalsCarryTheirName(ErrorCode code, int status) {
        var sent = new InternalDiningOrderController(null).businessFailure(BizException.of(code));
        assertThat(sent.getStatusCode().value()).isEqualTo(status);
        assertThat(sent.getHeaders().getFirst(InternalServiceResponses.ERROR_CODE_HEADER)).isEqualTo(code.name());
    }
}
