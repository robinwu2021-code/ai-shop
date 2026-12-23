package ai.neargo.shop.merchantbridge;

import static ai.neargo.shop.pay.client.PaySettleInternalApi.FOUND;
import static ai.neargo.shop.pay.client.PaySettleInternalApi.NOT_FOUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.merchant.paysync.PayServiceApplicationStore;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.merchant.service.MerchantAccountService.Blocker;
import ai.neargo.shop.pay.client.PaySettleInternalApi;
import ai.neargo.shop.pay.client.PaySettleInternalApi.EntityFacts;
import ai.neargo.shop.pay.client.PaySettleInternalApi.Fact;
import ai.neargo.shop.pay.client.PaySettleInternalApi.UnsettledFacts;
import ai.neargo.shop.pay.client.PaySettleInternalApi.UnsettledReq;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.http.HttpStatus;

@DisplayName("销户 · near-pay 未结事实：只有 canClose=true 才放行")
class MerchantPayUnsettledChecksTest {

    private final PaySettleInternalApi settle = mock(PaySettleInternalApi.class);
    private final StoreSyncProperties source = mock(StoreSyncProperties.class);
    private final PayServiceApplicationStore applications = mock(PayServiceApplicationStore.class);
    private final OpenOrderPort orders = mock(OpenOrderPort.class);
    private final MerchantPayUnsettledChecks checks = new MerchantPayUnsettledChecks(settle, source, applications, orders);

    @BeforeEach
    void scope() {
        when(source.sourceScope()).thenReturn("SCOPE");
    }

    private void answer(EntityFacts... items) {
        when(settle.unsettledFacts(any())).thenReturn(PortResult.ok(new UnsettledFacts(1, List.of(items))));
    }

    private static EntityFacts found(String entity, Boolean canClose, Fact... blockers) {
        return new EntityFacts(entity, FOUND, List.of("PM-" + entity), canClose, List.of(blockers), List.of());
    }

    private static EntityFacts notFound(String entity) {
        return new EntityFacts(entity, NOT_FOUND, List.of(), null, List.of(), List.of());
    }

    private static Fact fact(String code, int count) {
        return new Fact(code, "PM-1", "AGGREGATED", "TWD", count, 100L);
    }

    private List<String> codes(String... entities) {
        return checks.blockers(List.of(entities)).stream().map(Blocker::code).toList();
    }

    @Test
    @DisplayName("canClose=true 放行，只提示的事项不拦")
    void canCloseIsTheOnlyPass() {
        when(settle.unsettledFacts(new UnsettledReq("SCOPE", List.of("E1")))).thenReturn(PortResult.ok(
                new UnsettledFacts(1, List.of(new EntityFacts("E1", FOUND, List.of("PM-1"), true, List.of(),
                        List.of(fact("ITEM_UNBILLED", 3)))))));
        assertThat(codes("E1")).isEmpty();
        verifyNoInteractions(applications, orders);
    }

    @Test
    @DisplayName("没有主体就不用问")
    void nothingToAsk() {
        assertThat(checks.blockers(List.of())).isEmpty();
        verifyNoInteractions(settle);
    }

    @Test
    @DisplayName("同一件事的几个码并成一条，数取最大的；不同主体的数相加")
    void reasonsAreGrouped() {
        answer(found("E1", false, fact("ITEM_UNSETTLED", 3), fact("PAYABLE_BALANCE", 1), fact("REFUND_IN_PROGRESS", 2)),
                found("E2", false, fact("ITEM_UNSETTLED", 4), fact("RECEIVABLE_OPEN", 1)));
        assertThat(checks.blockers(List.of("E1", "E2"))).extracting(Blocker::code, Blocker::count)
                .containsExactlyInAnyOrder(tuple("PENDING_PAYOUT", 7), tuple("REFUND_IN_PROGRESS", 2),
                        tuple("PLATFORM_FEE_DUE", 1));
    }

    @Test
    @DisplayName("canClose=false 一定拦：原因不认识、或没给原因，都按「还有事项没了结」")
    void falseAlwaysBlocks() {
        answer(found("E1", false, fact("SOMETHING_NEW", 2)));
        assertThat(codes("E1")).containsExactly("PAY_UNSETTLED");
        answer(found("E1", false));
        assertThat(codes("E1")).containsExactly("PAY_UNSETTLED");
    }

    @Test
    @DisplayName("返回不完整不放行：canClose 缺、少一个主体、状态不认识、自相矛盾、没有 blockers")
    void incompleteAnswersBlock() {
        answer(found("E1", null));
        assertThat(codes("E1")).containsExactly("PAY_CHECK_UNAVAILABLE");
        answer(found("E1", true));
        assertThat(codes("E1", "E2")).containsExactly("PAY_CHECK_UNAVAILABLE");
        answer(new EntityFacts("E1", "PENDING", List.of(), true, List.of(), List.of()));
        assertThat(codes("E1")).containsExactly("PAY_CHECK_UNAVAILABLE");
        answer(found("E1", true, fact("BILL_UNPAID", 1)));
        assertThat(codes("E1")).containsExactly("PAY_CHECK_UNAVAILABLE");
        answer(new EntityFacts("E1", FOUND, List.of("PM-1"), true, null, null));
        assertThat(codes("E1")).containsExactly("PAY_CHECK_UNAVAILABLE");
    }

    @Test
    @DisplayName("超时、5xx、业务拒绝、空应答都不放行")
    void failuresBlock() {
        when(settle.unsettledFacts(any()))
                .thenThrow(new ResourceAccessException("t", new SocketTimeoutException()))
                .thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR))
                .thenThrow(new IllegalStateException("no address"))
                .thenReturn(PortResult.rejected("FORBIDDEN", List.of()))
                .thenReturn(PortResult.ok(null))
                .thenReturn(PortResult.ok(new UnsettledFacts(1, null)))
                .thenReturn(null);
        for (int i = 0; i < 7; i++) assertThat(codes("E1")).as("第 %d 种", i + 1).containsExactly("PAY_CHECK_UNAVAILABLE");
    }

    @Test
    @DisplayName("NOT_FOUND：本系统也没有开通和收款记录才放行；有任何一样就拦")
    void notFoundNeedsOwnEvidence() {
        answer(notFound("E1"));
        assertThat(codes("E1")).isEmpty();
        when(applications.applied("E1")).thenReturn(true);
        assertThat(codes("E1")).containsExactly("PAY_ACCOUNT_UNVERIFIED");
        when(applications.applied("E1")).thenReturn(false);
        when(orders.collectedThroughPay("E1")).thenReturn(true);
        assertThat(codes("E1")).containsExactly("PAY_ACCOUNT_UNVERIFIED");
    }

    @Test
    @DisplayName("NOT_FOUND 时查自己的数据失败：报错，不放行")
    void ownEvidenceFailureIsNotAPass() {
        answer(notFound("E1"));
        when(orders.collectedThroughPay("E1")).thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> checks.blockers(List.of("E1"))).hasMessage("db down");
    }

    @Test
    @DisplayName("超过 100 个主体分批问，有一批失败就整体不放行")
    void largeOwnersAreAskedInBatches() {
        List<String> many = IntStream.range(0, 150).mapToObj(i -> "E" + i).toList();
        List<Integer> sizes = new ArrayList<>();
        when(settle.unsettledFacts(any())).thenAnswer(call -> {
            UnsettledReq req = call.getArgument(0);
            sizes.add(req.entityNos().size());
            return PortResult.ok(new UnsettledFacts(1, req.entityNos().stream().map(e -> found(e, true)).toList()));
        });
        assertThat(checks.blockers(many)).isEmpty();
        assertThat(sizes).containsExactly(100, 50);

        doAnswer(call -> {
            UnsettledReq req = call.getArgument(0);
            if (req.entityNos().size() < 100) throw new IllegalStateException("second batch");
            return PortResult.ok(new UnsettledFacts(1, req.entityNos().stream().map(e -> found(e, true)).toList()));
        }).when(settle).unsettledFacts(any());
        assertThat(checks.blockers(many)).extracting(Blocker::code).containsExactly("PAY_CHECK_UNAVAILABLE");
    }
}
