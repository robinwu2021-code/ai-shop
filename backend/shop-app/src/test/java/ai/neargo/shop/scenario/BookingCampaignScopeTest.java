package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.portal.port.CampaignPortRouter;
import ai.neargo.shop.portal.port.MemberBookingCampaigns;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import ai.neargo.shop.spi.marketing.CampaignPort.PriceOffer;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookingCampaignScopeTest {
    /** 清单展示价不分开关都读新模型：以前开了开关、店里有一场特价，整张商品清单就打不开 */
    @Test
    void catalogShowsFlashPricesInsteadOfFailingTheWholeList() {
        var promotion = mock(ActivityPricingService.class);
        var goods = List.of("G", "G2");
        when(promotion.flashOffers(null, goods)).thenReturn(Map.of("G", new PriceOffer("ACT1", 50L)));
        var router = new CampaignPortRouter(promotion);
        router.setBookingCampaigns(mock(MemberBookingCampaigns.class));
        assertEquals(Map.of("G", 50L), router.flashPrices(goods));
    }

    @Test
    void bookingPriceUsesCanonicalFactsAndFailsClosedForApplicableActivities() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:booking_campaign;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE pmt_activity (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                  owner VARCHAR, benefit_type VARCHAR, status VARCHAR, deleted INT)
                """);
        jdbc.execute("INSERT INTO pmt_activity VALUES ('MAIN','other','other','MERCHANT','PRICE','RUNNING',0)");
        var promotion = mock(ActivityPricingService.class);
        var router = new CampaignPortRouter(promotion);
        router.setBookingCampaigns(new MemberBookingCampaigns(source));
        assertTrue(router.bookingFlashOffers("E", "S", List.of("G")).isEmpty());
        jdbc.execute("INSERT INTO pmt_activity VALUES ('MAIN','E',NULL,'MERCHANT','PRICE','RUNNING',0)");
        assertThrows(BizException.class, () -> router.bookingFlashOffers("E", "S", List.of("G")));
        jdbc.execute("DROP TABLE pmt_activity");
        assertThrows(BizException.class, () -> router.bookingFlashOffers("E", "S", List.of("G")));
        verifyNoInteractions(promotion);
    }
}
