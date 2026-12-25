package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.DiningQuoteReq;
import ai.neargo.shop.food.dto.DiningQuoteConfirmReq;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.impl.DiningPricingServiceImpl;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Selection;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Activities;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Manual;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import static org.assertj.core.api.Assertions.assertThat;

class DiningPricingServiceTest {
    private final CheckCartService carts = mock(CheckCartService.class);
    private final PricingCheckoutPort core = mock(PricingCheckoutPort.class);
    private final DiningPricingServiceImpl service = new DiningPricingServiceImpl(carts, core);
    private final CartAccess guest = new CartAccess("SESSION", "TOKEN", null);

    @Test void staffScopeAndOriginalCartVersionReachSharedCore() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        service.staffQuote("E", "S", "ACTOR", new DiningQuoteReq("C", 4, null), "KEY");
        verify(core).quoteStaff(new Scope("MAIN", "E", "S"), "ACTOR", source(), Selection.none(), "KEY");
    }
    @Test void customerCannotQuoteAnotherStoreThroughPath() {
        when(carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart("OTHER", 4, "OPEN")));
        assertThatThrownBy(() -> service.customerQuote("S", guest, new DiningQuoteReq("C", 4, null), "KEY"))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(core);
    }
    @Test void staleAndSubmittingCartsNeverEnterPricing() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 5, "OPEN")));
        assertThatThrownBy(() -> service.staffQuote("E", "S", "A", new DiningQuoteReq("C", 4, null), "KEY"))
                .isInstanceOf(BizException.class);
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "SUBMITTING")));
        assertThatThrownBy(() -> service.staffQuote("E", "S", "A", new DiningQuoteReq("C", 4, null), "KEY"))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(core);
    }
    @Test void guestCredentialsAreReauthorizedAndForwardedWithoutInventingBuyer() {
        when(carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        service.customerQuote("S", guest, new DiningQuoteReq("C", 4, Selection.none()), "KEY");
        verify(core).quoteCustomer(source(), new Credentials("SESSION", "TOKEN", null), Selection.none(), "KEY");
    }
    @Test void finalConfirmationUsesSameQuoteDigestAndCoreRevalidation() {
        when(carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        service.customerConfirm(guest, "Q", new DiningQuoteConfirmReq("C", 4, "a".repeat(64)));
        verify(core).revalidateCustomer(source(), new Credentials("SESSION", "TOKEN", null), "Q", "a".repeat(64));
    }
    @Test void revokedSourceAccessPreventsEvenOldQuoteLookup() {
        when(carts.customerGetCart("C", guest)).thenThrow(BizException.of(ai.neargo.shop.common.ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.customerGet(guest, "C", 4, "Q")).isInstanceOf(BizException.class);
        verifyNoInteractions(core);
    }
    private static Selection discounted() {
        return new Selection(List.of(), null, 0L, null, null, new Manual("AMOUNT", 300L, null, "等太久"));
    }
    /** 试算不用授权，下单时才核；折扣原样交给零售算 */
    @Test void staffDiscountReachesPricingAndComesBackOnTheQuote() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        var quote = new QuoteVO("Q", "CONFIRMED", "2026-12-24T00:00:00Z", 4, "a".repeat(64), "TWD", List.of(), null,
                "a".repeat(64), List.of(), discounted().manual());
        when(core.quoteStaff(new Scope("MAIN", "E", "S"), "A", source(), discounted(), "KEY")).thenReturn(quote);
        assertThat(service.staffQuote("E", "S", "A", new DiningQuoteReq("C", 4, discounted()), "KEY"))
                .isEqualTo(quote);
    }
    /** 同进程：零售说会员没有顾客账号，原样给店员 */
    @Test void aMemberWithoutAnAccountIsNamed() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        when(core.quoteStaff(any(), any(), any(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.MEMBER_ACCOUNT_REQUIRED));
        assertThatThrownBy(() -> service.staffQuote("E", "S", "A", new DiningQuoteReq("C", 4, null), "KEY"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.MEMBER_ACCOUNT_REQUIRED));
    }
    /** 零售没认出折扣就不给报价，免得按原价下单还以为打了折 */
    @Test void aQuoteThatDroppedTheDiscountIsNotReturned() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        when(core.quoteStaff(any(), any(), any(), any(), any())).thenReturn(new QuoteVO("Q", "CONFIRMED",
                "2026-12-24T00:00:00Z", 4, "a".repeat(64), "TWD", List.of(), null, "a".repeat(64)));
        assertThatThrownBy(() -> service.staffQuote("E", "S", "A", new DiningQuoteReq("C", 4, discounted()), "KEY"))
                .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                        .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }
    /** 活动、券也一样：旧零售不认识这一栏，会照原价报；店员和顾客都不能拿到这份报价 */
    @Test void aQuoteThatIgnoredTheChosenActivityOrCouponIsNotReturned() {
        when(carts.getCart("E", "S", "C")).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        when(carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        var ignored = new QuoteVO("Q", "CONFIRMED", "2026-12-24T00:00:00Z", 4, "a".repeat(64), "TWD", List.of(), null,
                "a".repeat(64));
        when(core.quoteStaff(any(), any(), any(), any(), any())).thenReturn(ignored);
        when(core.quoteCustomer(any(), any(), any(), any())).thenReturn(ignored);
        for (var selection : List.of(new Selection(List.of("CP1"), null, null),
                new Selection(List.of(), null, null, new Activities("AUTO", null), null, null),
                new Selection(List.of(), null, null, new Activities(null, List.of("A1")), null, null))) {
            var asked = new DiningQuoteReq("C", 4, selection);
            assertThatThrownBy(() -> service.staffQuote("E", "S", "A", asked, "KEY"))
                    .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                            .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
            assertThatThrownBy(() -> service.customerQuote("S", guest, asked, "KEY"))
                    .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                            .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        }
        // 明说不用活动的，与没选一样，不要求带回
        var none = new DiningQuoteReq("C", 4, new Selection(List.of(), null, null, new Activities("NONE", null), null, null));
        assertThat(service.staffQuote("E", "S", "A", none, "KEY")).isEqualTo(ignored);
    }
    /** 顾客不能给自己打折，也不能报别人的会员号 */
    @Test void customersCannotAskForADiscountOrNameAMember() {
        when(carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart("S", 4, "OPEN")));
        for (var selection : List.of(discounted(), new Selection(List.of(), null, 0L, null, "M1", null)))
            assertThatThrownBy(() -> service.customerQuote("S", guest, new DiningQuoteReq("C", 4, selection), "KEY"))
                    .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                            .isEqualTo(ErrorCode.BAD_REQUEST));
        verifyNoInteractions(core);
    }
    private static PricingSourceRef source() { return new PricingSourceRef("FOOD", "CART", "C", 4, null, null); }
    private static CartVO cart(String store, long version, String status) {
        return new CartVO("C", store, "CHECK", "SESSION", null, status, "H5", "DINE_IN", null,
                version, List.of());
    }
}
