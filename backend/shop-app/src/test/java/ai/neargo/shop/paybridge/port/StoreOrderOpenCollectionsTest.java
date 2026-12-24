package ai.neargo.shop.paybridge.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.BizLink;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.svc.client.ServiceCallException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.client.ResourceAccessException;

/** 订单改造 C6：取消门店订单前作废它还开着的收款码 / 付款链接 */
class StoreOrderOpenCollectionsTest {

    private final PayBizInternalApi api = mock(PayBizInternalApi.class);
    private final PaySourceLinkApi links = mock(PaySourceLinkApi.class);
    private final StoreSnapshotReader stores = mock(StoreSnapshotReader.class);
    private final StoreOrderOpenCollections open = opened(Map.of("p", api, "l", links));

    private StoreOrderOpenCollections opened(Map<String, Object> clients) {
        var beans = new StaticListableBeanFactory(clients);
        return new StoreOrderOpenCollections(beans.getBeanProvider(PayBizInternalApi.class),
                beans.getBeanProvider(PaySourceLinkApi.class), stores,
                new StoreSyncProperties(false, null, null, "MAIN", "TW", null, null, null));
    }

    private static BizLink link(String no, String status, long paid) {
        return new BizLink(no, status, "TWD", 1000, paid, 0, 1L, null);
    }

    private static LinkRow row(String no, String status) {
        return new LinkRow(no, 1000, "TWD", null, status, 1L, 2L, null, null, "U1", null);
    }

    private void receipts(BizLink... links) {
        when(api.receipts("ST1", "U1", "OS1")).thenReturn(PortResult.ok(new BizReceipts(List.of(links), List.of())));
    }

    @Test
    void pendingCodesAreVoidedAndFinishedOnesLeftAlone() {
        receipts(link("PO-OPEN", "PENDING", 0), link("PO-LATE", "EXPIRED", 0), link("PO-OLD", "VOIDED", 0));
        when(api.voidLink(eq("ST1"), eq("PO-OPEN"), any())).thenReturn(PortResult.ok(row("PO-OPEN", "VOIDED")));
        when(api.voidLink(eq("ST1"), eq("PO-LATE"), any())).thenReturn(PortResult.ok(row("PO-LATE", "EXPIRED")));

        assertThat(open.voidOpen("ST1", "OS1", "U1")).isTrue();
        verify(api).voidLink("ST1", "PO-OPEN", new PayBizInternalApi.VoidLinkReq("U1", "ORDER_CANCELLED"));
        verify(api, never()).voidLink(eq("ST1"), eq("PO-OLD"), any());
    }

    @Test
    void aCodeThatCannotBeVoidedOrIsPaidBlocksTheCancel() {
        receipts(link("PO-OPEN", "PENDING", 0));
        when(api.voidLink(eq("ST1"), eq("PO-OPEN"), any())).thenReturn(PortResult.ok(row("PO-OPEN", "PENDING")));
        assertThat(open.voidOpen("ST1", "OS1", "U1")).as("付款结果未定，near-pay 没关单").isFalse();

        receipts(link("PO-PAID", "PAID", 1000));
        assertThat(open.voidOpen("ST1", "OS1", "U1")).isFalse();
    }

    @Test
    void withoutCodesOrWithoutThePayServiceNothingBlocks() {
        receipts();
        assertThat(open.voidOpen("ST1", "OS1", "U1")).isTrue();
        assertThat(opened(Map.of()).voidOpen("ST1", "OS1", "U1")).isTrue();
    }

    private void refused(ErrorCode code) {
        when(api.receipts("ST1", "U1", "OS1")).thenReturn(new PortResult<>(null, code.name(), List.of()));
        when(stores.read("ST1")).thenReturn(Optional.of(new StoreSnapshotReader.Snapshot(7, "ST1", "E1", null, null,
                "TW", null, null, null, null, null, null, "ACTIVE", false, 1)));
    }

    private void history(boolean complete, boolean associated, boolean payments) {
        when(links.relinkCheck("MAIN", "E1", "7", "ST1")).thenReturn(new PaySourceLinkApi.StoreRelinkCheck(complete,
                false, associated, payments, false, List.of()));
    }

    private void refusesWith(ErrorCode code) {
        assertThatThrownBy(() -> open.voidOpen("ST1", "OS1", "U1")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** 5.45：从没关联过支付商户、也没有任何支付单的店，near-pay 拒绝列收款单，但不可能有开着的 */
    @Test
    void aStoreNeverLinkedToAPaymentMerchantHasNothingOpen() {
        refused(ErrorCode.PAY_FORBIDDEN);
        history(true, false, false);
        assertThat(open.voidOpen("ST1", "OS1", "U1")).isTrue();
    }

    /** 被拒而答不出「从没关联、没有支付单」的，照旧不让取消 */
    @Test
    void anyOtherRefusalStillBlocks() {
        refused(ErrorCode.PAY_FORBIDDEN);
        history(false, false, false);
        refusesWith(ErrorCode.PAY_FORBIDDEN);
        history(true, true, false);
        refusesWith(ErrorCode.PAY_FORBIDDEN);
        history(true, false, true);
        refusesWith(ErrorCode.PAY_FORBIDDEN);
        when(stores.read("ST1")).thenReturn(Optional.empty());
        refusesWith(ErrorCode.PAY_FORBIDDEN);

        refused(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        history(true, false, false);
        refusesWith(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
    }

    @Test
    void noAnswerFromThePayServiceStillBlocks() {
        when(api.receipts("ST1", "U1", "OS1")).thenThrow(new ResourceAccessException("controlled timeout"));
        assertThatThrownBy(() -> open.voidOpen("ST1", "OS1", "U1")).isInstanceOf(ServiceCallException.class);
        verifyNoInteractions(links);

        org.mockito.Mockito.reset(api);
        refused(ErrorCode.PAY_FORBIDDEN);
        when(links.relinkCheck("MAIN", "E1", "7", "ST1")).thenThrow(new ResourceAccessException("controlled timeout"));
        assertThatThrownBy(() -> open.voidOpen("ST1", "OS1", "U1")).isInstanceOf(ServiceCallException.class);
    }
}
