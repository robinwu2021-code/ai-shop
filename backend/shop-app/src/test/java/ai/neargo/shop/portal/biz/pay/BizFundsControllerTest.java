package ai.neargo.shop.portal.biz.pay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizFunds.Daily;
import ai.neargo.shop.pay.client.PayBizFunds.Overview;
import ai.neargo.shop.pay.client.PayBizFunds.Reconcile;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import java.net.SocketTimeoutException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("商户资金页 · 转发 near-pay")
class BizFundsControllerTest {

    private final PayBizInternalApi pay = mock(PayBizInternalApi.class);
    private final BizFundsController funds = new BizFundsController(pay);
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void owner() {
        LoginUser user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        as(true, Set.of("S1", "S2"));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void as(boolean owner, Set<String> stores) {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), stores, "S1", owner));
    }

    private static void refused(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** near-pay 接口文档 §2.2 的样例：费用不知道 */
    private static final String OVERVIEW = """
            {"value": {"currency": "TWD", "from": "2026-12-01", "to": "2026-12-23", "generatedAt": 1798012800000,
              "collected": {"count": 2, "amountMinor": 150000}, "refunded": {"count": 0, "amountMinor": 0}, "netMinor": 150000,
              "fundsPath": "DIRECT", "feeMinor": null, "feeEstimated": false, "feeKnown": false,
              "paidOutMinor": 0, "estimatedPaidOutMinor": null, "pendingMinor": 0, "unscheduledMinor": 0,
              "payoutSource": "ESTIMATED", "diffCount": 0, "reconcileCoverage": "SELF_CHECK_ONLY",
              "byFundsPath": [{"fundsPath": "DIRECT", "money": {"count": 2, "collectedMinor": 150000, "refundCount": 0,
                "refundedMinor": 0, "netMinor": 150000, "feeMinor": null, "feeEstimated": false, "feeKnown": false,
                "paidOutMinor": 0, "estimatedPaidOutMinor": null, "pendingMinor": 0, "unscheduledMinor": 0}}],
              "channels": [{"channel": "NEWEBPAY", "fundsPath": "DIRECT", "payMethods": ["CARD"], "count": 2,
                "collectedMinor": 150000, "refundCount": 0, "refundedMinor": 0, "netMinor": 150000, "feeMinor": null,
                "feeEstimated": false, "feeKnown": false, "paidOutMinor": 0, "estimatedPaidOutMinor": null, "pendingMinor": 0,
                "unscheduledMinor": 0, "settleCycle": null, "nextPayoutDate": null, "payoutDateBasis": null}]},
             "errorCode": null, "args": []}
            """;

    @Test
    @DisplayName("费用不知道原样回 null，不变成 0，也不省掉字段")
    void unknownFeeStaysNull() {
        PortResult<Overview> r = json.readValue(OVERVIEW, json.getTypeFactory()
                .constructParametricType(PortResult.class, Overview.class));
        when(pay.fundsOverview(eq("S1"), eq("U1"), eq("2026-12-01"), eq("2026-12-23"))).thenReturn(r);
        JsonNode out = json.readTree(json.writeValueAsString(funds.overview("2026-12-01", "2026-12-23")));
        assertThat(out).isEqualTo(json.readTree(OVERVIEW).get("value"));
        assertThat(out.has("feeMinor")).isTrue();
        assertThat(out.get("feeMinor").isNull()).isTrue();
    }

    @Test
    @DisplayName("没有渠道账单时渠道笔数是 null")
    void channelCountMayBeUnknown() {
        LocalDate day = LocalDate.of(2026, 12, 1);
        when(pay.fundsReconcile("S1", "U1", null, null)).thenReturn(PortResult.ok(
                new Reconcile(day, day, "SELF_CHECK_ONLY", 3, null, List.of(), List.of(), "TWD")));
        assertThat(funds.reconcile(null, null).channelCount()).isNull();
    }

    @Test
    @DisplayName("支付服务超时回 10505；业务拒绝还原成同一个错误码")
    void failuresAreNotZeros() {
        when(pay.fundsOverview(any(), any(), any(), any()))
                .thenThrow(new ResourceAccessException("t", new SocketTimeoutException()))
                .thenReturn(PortResult.rejected("BAD_REQUEST", List.of()));
        refused(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE, () -> funds.overview(null, null));
        refused(ErrorCode.BAD_REQUEST, () -> funds.overview(null, null));
    }

    @Test
    @DisplayName("看整个主体：只有店主能看，逐店查；超过 50 家或范围写错就拒绝")
    void entityScope() {
        LocalDate day = LocalDate.of(2026, 12, 1);
        when(pay.fundsDaily(any(), any(), any(), any(), any())).thenReturn(PortResult.ok(
                new Daily("TWD", day, day, "2026-12", "STORE", 1, List.of())));
        assertThat(funds.daily("2026-12", null, null, "ENTITY").storeCount()).isEqualTo(2);
        verify(pay, times(2)).fundsDaily(any(), any(), eq("2026-12"), any(), any());
        assertThat(funds.daily("2026-12", null, null, "STORE").scope()).isEqualTo("STORE");
        refused(ErrorCode.BAD_REQUEST, () -> funds.daily(null, null, null, "ALL"));
    }

    @Test
    @DisplayName("看整个主体：店员 10403，51 家店拒绝，都不去查支付")
    void entityScopeRefusals() {
        as(false, Set.of("S1"));
        refused(ErrorCode.FORBIDDEN, () -> funds.daily(null, null, null, "ENTITY"));
        as(true, IntStream.range(0, 51).mapToObj(i -> "S" + i).collect(Collectors.toSet()));
        refused(ErrorCode.FUNDS_ENTITY_TOO_MANY_STORES, () -> funds.daily(null, null, null, "ENTITY"));
        verifyNoInteractions(pay);
    }
}
