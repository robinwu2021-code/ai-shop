package ai.neargo.shop.food.channel.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Quote;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 独立部署的餐饮：活动、券被核心明确拒绝时要还原成同一个错误码，结帐才知道可以退回桌台。 */
class CoreIndustryStoreOrderPortImplTest {
    private final IndustryStoreOrderInternalApi api = mock(IndustryStoreOrderInternalApi.class);
    private final CoreIndustryStoreOrderPortImpl port = new CoreIndustryStoreOrderPortImpl(() -> api);
    private final CreateCommand command =
            new CreateCommand("E", "S", "U", "FOOD", "DINE_IN", "FSET-1", "FSET-1", "CNY", List.of(), 0);

    private static ServiceCallException failure(int status, String code) {
        return new ServiceCallException(CallOutcome.values()[0], "platform", status, "refused", null, code, null);
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void refusalsComeBackAsTheirOwnCode() {
        when(api.create(any())).thenThrow(failure(409, "ACTIVITY_CHOICE_UNAVAILABLE"));
        when(api.quote(any())).thenThrow(failure(409, "COUPON_NOT_APPLICABLE"));
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> port.create(command));
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> port.quote(command));
    }

    /** 不在约定里的错误码、旧核心不带错误码：仍按状态码 */
    @Test
    void otherFailuresKeepTheStatusMapping() {
        when(api.create(any())).thenThrow(failure(409, null));
        when(api.quote(any())).thenThrow(failure(503, "SOMETHING_ELSE"));
        assertCode(ErrorCode.CONFLICT, () -> port.create(command));
        assertCode(ErrorCode.PRICING_OWNER_UNSUPPORTED, () -> port.quote(command));
    }

    @Test
    void anImpossibleQuoteIsNotTrusted() {
        when(api.quote(any())).thenReturn(new Quote(100, 200, List.of()));
        assertCode(ErrorCode.PRICING_OWNER_UNSUPPORTED, () -> port.quote(command));
    }

    /** 查谁收款、谁取消：照样转给核心；旧核心没有这个地址，明确回查不到，由操作记录当没有。 */
    @Test
    void closingsAreAskedOfTheCore() {
        var closing = new Closing("SO", Closing.PAID, 1, new Actor(Actor.STAFF, "U8"), null, List.of());
        when(api.closings(new IndustryStoreOrderInternalApi.Closings("E", "S", List.of("SO"))))
                .thenReturn(List.of(closing)).thenReturn(null).thenThrow(failure(404, null));
        assertThat(port.closings("E", "S", List.of("SO"))).containsExactly(closing);
        assertCode(ErrorCode.PRICING_OWNER_UNSUPPORTED, () -> port.closings("E", "S", List.of("SO")));
        assertCode(ErrorCode.NOT_FOUND, () -> port.closings("E", "S", List.of("SO")));
    }
}
