package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.portal.port.CampaignPortRouter;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.spi.marketing.CampaignPort.AppliedActivity;
import ai.neargo.shop.spi.marketing.CampaignPort.Discount;
import ai.neargo.shop.spi.marketing.CampaignPort.GoodsLine;
import ai.neargo.shop.spi.marketing.CampaignPort.MerchantAmount;
import ai.neargo.shop.spi.marketing.CampaignPort.MerchantDiscount;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CustomerParty;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 《TDD-活动与营销活动的合并》第②步：路由只走新模型，柜台没有活动。 */
class CampaignRouterLegacyRetiredTest {
    private final ActivityPricingService promotion = mock(ActivityPricingService.class);
    private final CampaignPortRouter router = new CampaignPortRouter(promotion, JsonMapper.builder().build());
    private final CustomerParty party = new CustomerParty("GUEST", null, "GST1", 1L);
    private final List<MerchantAmount> groups = List.of(new MerchantAmount("E1", 1000, 1, "S1",
            List.of(new GoodsLine("G1", 1000, 1)), false));

    @Test
    void counterHasNoActivitiesAndSealsTheEmptySelection() {
        var result = router.counterCandidates(party, groups, Map.of());
        assertTrue(result.candidates().isEmpty());
        assertEquals(Discount.none().total(), result.selected().total());
        assertTrue(result.seal().selectedRules().isEmpty());
        assertDoesNotThrow(() -> router.requireCounterSelection(party, groups, Map.of(), result.seal(),
                result.selected()));
        assertDoesNotThrow(() -> router.commitCounter(party, "OD1", Discount.none()));
    }

    @Test
    void explicitCounterChoiceIsUnavailable() {
        assertEquals(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, assertThrows(BizException.class,
                () -> router.counterCandidates(party, groups, Map.of("E1", "CMP1"))).errorCode());
    }

    @Test
    void counterCommitRejectsAnyDiscount() {
        var applied = new AppliedActivity("CMP1", "E1", 100, 1, 0L, null, "old", "S1");
        var discount = new Discount(100, List.of(new MerchantDiscount("E1", 100, "S1")), List.of(applied));
        assertEquals(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, assertThrows(BizException.class,
                () -> router.commitCounter(party, "OD1", discount)).errorCode());
        assertEquals(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, assertThrows(BizException.class,
                () -> router.requireCounterSelection(party, discount)).errorCode());
    }

    @Test
    void ordinarySelectionOfAnActivityOutsideTheNewModelIsRejected() {
        when(promotion.ownsActivity("CMP1")).thenReturn(false);
        var applied = new AppliedActivity("CMP1", "E1", 100, 1, 0L, null, "old", "S1");
        var discount = new Discount(100, List.of(new MerchantDiscount("E1", 100, "S1")), List.of(applied));
        assertEquals(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, assertThrows(BizException.class,
                () -> router.requireOrdinarySelection("U1", discount)).errorCode());
    }
}
