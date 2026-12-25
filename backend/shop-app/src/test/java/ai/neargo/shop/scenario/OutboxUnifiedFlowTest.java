package ai.neargo.shop.scenario;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import ai.neargo.shop.spi.trade.OrderEvents;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.UUID;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

// 进销存发件箱（inv_outbox）随内嵌进销存退役（TDD-进销存独立服务与多业态 §2.36）：商城里已没有 invDataSource，
// 这里只开平台这一路；进销存来的事件经 acceptInventory 落进平台发件箱，下面仍有用例守着。
// 「退货入库事件的发件箱状态」那条用例一并去掉：11f2a34c29 起退货入库改成同步调进销存服务
// （RemoteInventoryStockPort#receiveReturn），INV_MIRROR_RETURN_RECEIPT 在平台发件箱里没有消费者，
// 发进去按设计直接是 FAILED / NO_CONSUMER，也没有生产代码再按它查状态。
@SpringBootTest(properties = {
        "shop.outbox.sources.platform.mode=unified",
        "shop.outbox.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:shop_outbox;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class OutboxUnifiedFlowTest {
    @Autowired UnifiedOutboxFacade facade;
    @Autowired OutboxEventBus events;
    @Autowired @Qualifier("transactionManager") PlatformTransactionManager platformTx;
    @Autowired @Qualifier("dataSource") DataSource platform;

    @Test
    void payBridgeConsumersHaveStableRegistrationAndOwnerTransactionBoundaries() {
        Map<String, Boolean> boundaries = Map.ofEntries(
                Map.entry("entitlement-batch-prepared", true),
                Map.entry("entitlement-notification", true),
                Map.entry("entitlement-order-use-decision", true),
                Map.entry("entitlement-exception-notification", false));
        boundaries.forEach((id, external) -> {
            var registered = facade.handler("PLATFORM", id);
            assertThat(registered).as("stable consumer %s must be registered", id).isNotNull();
            assertThat(registered.externalWorkflow()).as("owner transaction boundary for %s", id)
                    .isEqualTo(external);
        });
    }

    @Test
    void actualPlatformPublisherJoinsBusinessRollback() {
        String order="OB-"+UUID.randomUUID();
        new TransactionTemplate(platformTx).executeWithoutResult(s -> {
            events.publish(new OrderEvents.OrderPaid(order,"U1",1,"WECHAT"));
            s.setRollbackOnly();
        });
        assertThat(new JdbcTemplate(platform).queryForObject(
                "SELECT COUNT(*) FROM sys_outbox WHERE aggregate_id=?",Long.class,order)).isZero();
    }
    @Test
    void legacyInventoryIngressPreservesVersionOnePayloadAndOriginalIdentity() {
        String original = "LEGACY-"+UUID.randomUUID();
        String payload = "{\"docNo\":\"DOC-V1\",\"ownerId\":\"OWNER\"}";
        Instant occurred = Instant.parse("2026-10-19T00:00:00Z");
        var first = facade.acceptInventory(original,"OWNER","DocumentPosted",payload,occurred);
        var again = facade.acceptInventory(original,"OWNER","DocumentPosted",payload,occurred);
        assertThat(again.eventNo()).isEqualTo(first.eventNo());
        var row = new JdbcTemplate(platform).queryForMap("SELECT schema_version,stream_key,payload FROM sys_outbox WHERE event_no=?",first.eventNo());
        assertThat(((Number)row.get("schema_version")).intValue()).isEqualTo(1);
        assertThat(row.get("stream_key")).isEqualTo("INVENTORY:DOCUMENT:DOC-V1");
        assertThat(new tools.jackson.databind.ObjectMapper().readTree((String)row.get("payload")).path("payload").asString()).isEqualTo(payload);
    }
}
