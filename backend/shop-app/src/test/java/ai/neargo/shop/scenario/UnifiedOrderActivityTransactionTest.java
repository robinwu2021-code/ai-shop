package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.SaveDraft;
import ai.neargo.shop.promotion.service.ActivityCapabilityEvidence;
import ai.neargo.shop.promotion.service.ActivityMarketingSummaryService;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.promotion.service.ActivityVersionService;
import ai.neargo.shop.promotion.service.EntitlementScopeValidationService;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.promotion.ActivityCapability;
import ai.neargo.shop.trade.service.OrderService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real order facts, accounting mappers and transaction boundaries; only admission is a fixture. */
@SpringBootTest(properties={"shop.promotion.activity.enabled=true","shop.promotion.presets.enabled=true","shop.promotion.presets.enabled-codes=AP009",
        "spring.datasource.url=jdbc:h2:mem:unified-order-activity-tx;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:unified-order-activity-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
@Import(UnifiedOrderActivityTransactionTest.Readiness.class)
class UnifiedOrderActivityTransactionTest {
    @Autowired ActivityVersionService versions;
    @Autowired ActivityPricingService pricing;
    @Autowired ActivityMarketingSummaryService summary;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired @Qualifier("transactionManager") PlatformTransactionManager manager;
    @MockitoBean EntitlementScopeValidationService admission;

    @Test void commitReplayAndActualOrderCancellationKeepOneLedgerAndReturnCapacityOnce() {
        var fixture=activity();
        String order=order(fixture,"U-TX");
        var discount=pricing.autoDiscount("U-TX",basket(fixture));
        assertThat(discount.total()).isEqualTo(100);
        tx().executeWithoutResult(status->pricing.commit("U-TX",order,discount));
        tx().executeWithoutResult(status->pricing.commit("U-TX",order,discount));
        assertUsage(fixture,1,100,1);
        assertThat(jdbc.queryForList("SELECT activity_version_no FROM ent_usage WHERE activity_no=?",
                String.class,fixture.activity())).containsExactly(fixture.version());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ent_usage WHERE activity_no=?",Integer.class,fixture.activity())).isEqualTo(1);
        var before=summary.summarize(fixture.actor(),null,Instant.now().minusSeconds(120),Instant.now().plusSeconds(120));
        assertThat(before.metrics()).hasSize(1);
        assertThat(before.metrics().getFirst().amountMinor()).isEqualTo(100);
        orders.cancelByPlatform(order,"未付款取消","OP-TX");
        tx().executeWithoutResult(status->pricing.release(order));
        assertUsage(fixture,0,0,0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ent_usage WHERE activity_no=? AND usage_type='REVERSAL'",Integer.class,fixture.activity())).isEqualTo(1);
        assertThat(summary.summarize(fixture.actor(),null,Instant.now().minusSeconds(120),Instant.now().plusSeconds(120)).metrics()).isEmpty();
    }

    @Test void personalLimitFailureRollsBackEarlierGlobalBudgetReservationAndWritesNoPartialFacts() {
        var fixture=activity();
        String first=order(fixture,"U-TX");
        var discount=pricing.autoDiscount("U-TX",basket(fixture));
        tx().executeWithoutResult(status->pricing.commit("U-TX",first,discount));
        String second=order(fixture,"U-TX");
        assertThatThrownBy(()->tx().executeWithoutResult(status->pricing.commit("U-TX",second,discount)))
                .isInstanceOf(BizException.class);
        assertUsage(fixture,1,100,1);
        assertThat(jdbc.queryForObject("SELECT quota_held+budget_held_minor FROM pmt_quota WHERE quota_dimension='TOTAL' AND activity_no=?",Long.class,fixture.activity())).isZero();
        assertThat(jdbc.queryForObject("SELECT quota_held FROM pmt_quota WHERE quota_dimension='PER_USER' AND activity_no=? AND user_no='U-TX'",Integer.class,fixture.activity())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ent_usage WHERE source_order_no=?",Integer.class,second)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ent_usage WHERE activity_no=?",Integer.class,fixture.activity())).isEqualTo(1);
    }

    @Test void activityFilterAppliesToOrderDiscounts() {
        var fixture=activity();
        String order=order(fixture,"U-TX");
        var selected=pricing.autoDiscount("U-TX",basket(fixture));
        tx().executeWithoutResult(status->pricing.commit("U-TX",order,selected));
        var at=Instant.now();
        var from=at.minusSeconds(120);
        var to=at.plusSeconds(120);
        assertThat(summary.summarize(fixture.actor(),null,fixture.activity(),from,to).metrics())
                .extracting(ActivityMarketingSummaryService.Metric::amountMinor).containsExactly(100L);
        assertThat(summary.summarize(fixture.actor(),null,"A-OTHER",from,to).metrics()).isEmpty();
    }

    @Test void couponsGivenByTheActivityAreCountedFromUsageAndRevertedOnesAreNot() {
        var fixture=activity();
        couponUsed(fixture,"ACTIVITY",fixture.activity(),25L,"COMMITTED",null);
        couponUsed(fixture,"ACTIVITY",fixture.activity(),0L,"COMMITTED",fixture.store());
        couponUsed(fixture,"ACTIVITY",fixture.activity(),40L,"REVERTED",null);
        couponUsed(fixture,"CLAIM",fixture.activity(),70L,"COMMITTED",null);
        var from=Instant.now().minusSeconds(120);
        var to=Instant.now().plusSeconds(120);
        assertThat(summary.summarize(fixture.actor(),null,fixture.activity(),from,to).metrics()).containsExactly(
                new ActivityMarketingSummaryService.Metric("COUPON_DISCOUNT","TWD",25L,1L),
                new ActivityMarketingSummaryService.Metric("RIGHTS_USED",null,null,2L,2L));
        assertThat(summary.summarize(fixture.actor(),null,"A-OTHER",from,to).metrics()).isEmpty();
    }

    /** 一张券：发放记录、券、一条使用记录 */
    private void couponUsed(Fixture fixture,String sourceType,String sourceNo,long amount,String status,String store) {
        String no=id();
        String entity=fixture.actor().entityNo();
        jdbc.update("INSERT INTO ent_grant (tenant_no,grant_no,grant_type,source_type,source_no,"
                + "template_version_no,user_no,entity_no,quantity,status,created_at,updated_at) "
                + "VALUES ('MAIN',?,'ISSUE',?,?,'TV-TX','U-TX',?,1,'COMMITTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",no,sourceType,sourceNo,entity);
        jdbc.update("INSERT INTO ent_instance (tenant_no,instance_no,template_version_no,grant_no,unit_index,"
                + "user_no,entity_no,kind,status,created_at,updated_at) VALUES ('MAIN',?,'TV-TX',?,1,'U-TX',?,'ORDER_COUPON','ACTIVE',"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",no,no,entity);
        jdbc.update("INSERT INTO ent_usage (tenant_no,usage_no,usage_type,promo_type,instance_no,operation_no,"
                + "user_no,entity_no,store_no,units,amount_minor,currency,status,occurred_at,created_at,updated_at) "
                + "VALUES ('MAIN',?,'USE','ENTITLEMENT',?,?,'U-TX',?,?,1,?,'TWD',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                no,no,no,entity,store,amount,status,LocalDateTime.now(ZoneOffset.UTC));
    }

    @Test void currencyIsCheckedWhenPublishingAndActivitiesPublishedWithTheOldLabelKeepWorking() {
        assertThatThrownBy(()->activity("CNY")).isInstanceOf(BizException.class);
        var fixture=activity();
        jdbc.update("UPDATE pmt_activity_version SET rule_snapshot=REPLACE(rule_snapshot,'\"TWD\"','\"CNY\"') WHERE activity_no=?",fixture.activity());
        jdbc.update("UPDATE pmt_quota SET currency='CNY' WHERE activity_no=?",fixture.activity());
        String order=order(fixture,"U-TX");
        var discount=pricing.autoDiscount("U-TX",basket(fixture));
        assertThat(discount.total()).isEqualTo(100);
        tx().executeWithoutResult(status->pricing.commit("U-TX",order,discount));
        assertUsage(fixture,1,100,1);
    }

    /** 正式库的编号列是 32 位 */
    private static String id() { return UUID.randomUUID().toString().replace("-","").substring(0,20); }
    private Fixture activity() { return activity("TWD"); }
    private Fixture activity(String currency) {
        var actor=new ActivityActor("MAIN","M-TX-"+id(),"OP-TX",null);
        String store="S-TX-"+id();
        var definition=new UnifiedActivityDefinition("满额优惠","ORDER","AP009",1,new RedemptionScope("STORES",List.of(store)),null,
                new UnifiedActivityDefinition.Schedule("ONE_OFF",Instant.now().minusSeconds(30),Instant.now().plusSeconds(3600),"UTC",List.of(),null,null),
                new UnifiedActivityDefinition.Rule(1,new UnifiedActivityDefinition.Trigger("AMOUNT",1000L,null),
                        List.of(new UnifiedActivityDefinition.Benefit("CUT",100L,null,null,null)),List.of()),10L,1000L,1,currency);
        var draft=versions.saveDraft(actor,new SaveDraft(null,null,definition),key());
        var published=versions.publish(actor,draft.activityNo(),draft.revision(),key());
        return new Fixture(actor,store,draft.activityNo(),published.versionNo());
    }
    private String order(Fixture f,String user) {
        String order="O-TX-"+id(); String sub="SO-TX-"+id();
        jdbc.update("INSERT INTO ord_pay_group(pay_group_no,user_no,status,goods_amount,discount_amount,pay_amount,created_at,updated_at) VALUES (?,?,'WAIT_PAY',1000,100,900,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",order,user);
        jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,fulfillment,goods_amount,discount_amount,pay_amount,created_at,updated_at) VALUES (?,?,?,?,?,'WAIT_PAY','STORE_PICKUP',1000,100,900,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",sub,order,user,f.actor().entityNo(),f.store());
        jdbc.update("INSERT INTO ord_item(store_order_no,pay_group_no,goods_no,sku_no,price,qty,amount,created_at,updated_at) VALUES (?,?,'G-TX','SKU-TX',1000,1,1000,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",sub,order);
        return order;
    }
    private List<CampaignPort.MerchantAmount> basket(Fixture f) {
        return List.of(new CampaignPort.MerchantAmount(f.actor().entityNo(),1000,1,f.store()));
    }
    private void assertUsage(Fixture f,long quota,long amount,int personal) {
        assertThat(jdbc.queryForObject("SELECT quota_used FROM pmt_quota WHERE quota_dimension='TOTAL' AND activity_no=?",Long.class,f.activity())).isEqualTo(quota);
        assertThat(jdbc.queryForObject("SELECT budget_used_minor FROM pmt_quota WHERE quota_dimension='TOTAL' AND activity_no=?",Long.class,f.activity())).isEqualTo(amount);
        assertThat(jdbc.queryForObject("SELECT quota_used FROM pmt_quota WHERE quota_dimension='PER_USER' AND activity_no=? AND user_no='U-TX'",Integer.class,f.activity())).isEqualTo(personal);
    }
    private TransactionTemplate tx() { return new TransactionTemplate(manager); }
    private String key() { return "K"+id(); }
    private record Fixture(ActivityActor actor,String store,String activity,String version) { }
    @TestConfiguration static class Readiness {
        @Bean ActivityCapabilityEvidence transactionFixtureEvidence() { return actor->EnumSet.allOf(ActivityCapability.class); }
    }
}
