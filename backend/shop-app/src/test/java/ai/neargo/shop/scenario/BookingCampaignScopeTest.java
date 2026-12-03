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
import tools.jackson.databind.json.JsonMapper;
import ai.neargo.shop.spi.marketing.CampaignPort.PriceOffer;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookingCampaignScopeTest {
    @Test
    void catalogPricingUsesProductEntitiesAndRejectsUnprovedBasePrices() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:catalog_campaign;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE pmt_activity (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                  owner VARCHAR, benefit_type VARCHAR, status VARCHAR, deleted INT)
                """);
        jdbc.execute("""
                INSERT INTO pmt_activity VALUES ('MAIN','other','another','MERCHANT','PRICE','RUNNING',0),
                  ('OTHER','E',NULL,'MERCHANT','PRICE','RUNNING',0),
                  ('MAIN','E',NULL,'MERCHANT','PRICE','ENDED',0)
                """);
        var promotion = mock(ActivityPricingService.class);
        var router = new CampaignPortRouter(promotion, JsonMapper.builder().build());
        router.setBookingCampaigns(new MemberBookingCampaigns(source));
        assertEquals(Map.of(), router.catalogFlashPrices(List.of("G", "G2"), List.of("E", "E2", "E")));
        jdbc.execute("INSERT INTO pmt_activity VALUES ('MAIN','E2','other-store','MERCHANT','PRICE','RUNNING',0)");
        assertEquals(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE, assertThrows(BizException.class,
                () -> router.catalogFlashPrices(List.of("G", "G2"), List.of("E", "E2"))).errorCode());
        jdbc.execute("DELETE FROM pmt_activity WHERE entity_no='E2'");
        jdbc.execute("INSERT INTO pmt_activity VALUES ('MAIN',NULL,NULL,'PLATFORM','PRICE','RUNNING',0)");
        assertThrows(BizException.class, () -> router.catalogFlashPrices(List.of("G"), List.of("E")));
        jdbc.execute("DROP TABLE pmt_activity");
        assertThrows(BizException.class, () -> router.catalogFlashPrices(List.of("G"), List.of("E")));
        verifyNoInteractions(promotion);
    }

    /** 老模型下线（合并 TDD 第②步）：普通目录价只来自新模型 */
    @Test
    void ordinaryCatalogTakesFlashPricesFromTheActivityModelOnly() {
        var promotion = mock(ActivityPricingService.class);
        var goods = List.of("G");
        when(promotion.flashOffers(null, goods, Map.of(), false)).thenReturn(Map.of("G", new PriceOffer("ACT1", 50L)));
        assertEquals(Map.of("G", 50L), new CampaignPortRouter(promotion, JsonMapper.builder().build())
                .catalogFlashPrices(goods, List.of("E")));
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
        var router = new CampaignPortRouter(promotion, JsonMapper.builder().build());
        router.setBookingCampaigns(new MemberBookingCampaigns(source));
        assertTrue(router.bookingFlashOffers("E", "S", List.of("G")).isEmpty());
        jdbc.execute("INSERT INTO pmt_activity VALUES ('MAIN','E',NULL,'MERCHANT','PRICE','RUNNING',0)");
        assertThrows(BizException.class, () -> router.bookingFlashOffers("E", "S", List.of("G")));
        jdbc.execute("DROP TABLE pmt_activity");
        assertThrows(BizException.class, () -> router.bookingFlashOffers("E", "S", List.of("G")));
        verifyNoInteractions(promotion);
    }
}
