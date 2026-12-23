package ai.neargo.shop.paybridge.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.BizLink;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 订单改造 C6：取消门店订单前作废它还开着的收款码 / 付款链接 */
class StoreOrderOpenCollectionsTest {

    private final PayBizInternalApi api = mock(PayBizInternalApi.class);
    private final StoreOrderOpenCollections open = new StoreOrderOpenCollections(
            new StaticListableBeanFactory(Map.of("p", api)).getBeanProvider(PayBizInternalApi.class));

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
        var none = new StoreOrderOpenCollections(new StaticListableBeanFactory(Map.of())
                .getBeanProvider(PayBizInternalApi.class));
        assertThat(none.voidOpen("ST1", "OS1", "U1")).isTrue();
    }
}
