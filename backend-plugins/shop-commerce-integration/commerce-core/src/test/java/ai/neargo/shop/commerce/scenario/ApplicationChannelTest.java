package ai.neargo.shop.commerce.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.commerce.dto.AuthorizeChannelAccountReq;
import ai.neargo.shop.commerce.dto.SaveProductProfileReq;
import ai.neargo.shop.commerce.service.impl.ChannelAuthorizationServiceImpl;
import ai.neargo.shop.commerce.service.ChannelInboundService;
import ai.neargo.shop.commerce.service.impl.ChannelInboundServiceImpl;
import ai.neargo.shop.commerce.service.impl.ChannelOrderServiceImpl;
import ai.neargo.shop.commerce.service.impl.ProviderServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway;
import ai.neargo.shop.spi.commerce.ChannelInboundHandler;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway;
import ai.neargo.shop.spi.commerce.ChannelProductProfilePort;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

class ApplicationChannelTest {
    static final class Shared implements ChannelInboundGateway.Application {
        String type = "ORDER_CREATED";
        String store = "REMOTE_STORE";
        Runnable beforeCommit = () -> {};
        final AtomicInteger calls = new AtomicInteger();

        public String profileNo() { return "PP"; }
        public Set<Capability> capabilities() { return Set.of(Capability.ORDER); }
        public ApplicationEndpoint applicationEndpoint() { return new ApplicationEndpoint("TEST", "APP"); }

        public String verifyStore(RawMessage message) {
            calls.incrementAndGet();
            if (store == null) throw new VerificationRejected();
            return store;
        }

        public Verified verify(Endpoint endpoint, RawMessage message) {
            beforeCommit.run();
            return new Verified("EVENT", "EVENT", type, store, "ORDER", null,
                    message.receivedAt(), "AUTH", "proof");
        }

        public Ack acknowledge(Verified event) { return new Ack(200, "text/plain", ""); }
    }

    @Test
    void sharedEndpointResolvesOneActiveConnectionAndPreservesReceipts() {
        var gateway = new Shared();
        var message = new ChannelInboundPersistenceTest().message("original");
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelInboundGateway.class, () -> gateway),
                s -> {
                    var service = s.context().getBean(ChannelInboundService.class);
                    assertThatThrownBy(() -> service.receive("TEST", "CON", message)).isInstanceOf(BizException.class);
                    assertThatThrownBy(() -> service.receive("OTHER", "APP", message)).isInstanceOf(BizException.class);
                    gateway.store = null;
                    assertThatThrownBy(() -> service.receive("TEST", "APP", message))
                            .isInstanceOf(ChannelInboundGateway.VerificationRejected.class);
                    gateway.store = "UNKNOWN";
                    assertThatThrownBy(() -> service.receive("TEST", "APP", message)).isInstanceOf(BizException.class);
                    gateway.store = "REMOTE_STORE";
                    // Only CATALOG has been granted. No order receipt should be persisted yet.
                    assertThatThrownBy(() -> service.receive("TEST", "APP", message)).isInstanceOf(BizException.class);
                    s.sql().update("UPDATE cim_authorization_revision SET granted_scopes='[\"ORDER\"]'");
                    assertThat(service.receive("TEST", "APP", message).body()).isEmpty();
                    assertThat(service.receive("TEST", "APP", message).status()).isEqualTo(200);
                    assertThat(s.sql().queryForObject("select connection_no from cim_inbound_event", String.class))
                            .isEqualTo("CON");
                    assertThat(s.sql().queryForList("select connection_no from cim_inbound_receipt", String.class))
                            .containsExactly("CON", "CON");
                    gateway.beforeCommit = () -> s.sql().update("update cim_authorization_revision set status='REVOKED'");
                    assertThatThrownBy(() -> service.receive("TEST", "APP", message)).isInstanceOf(BizException.class);
                    assertThat(s.sql().queryForObject("select count(*) from cim_inbound_receipt", Integer.class))
                            .isEqualTo(2);
                });
    }

    @Test
    void routesTwoStoresAndChecksGrantsAgainBeforeDispatch() {
        var gateway = new Shared();
        var original = new ChannelInboundPersistenceTest().message("original");
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelInboundGateway.class, () -> gateway),
                s -> {
                    var service = s.context().getBean(ChannelInboundService.class);
                    s.sql().update("UPDATE cim_authorization_revision SET granted_scopes='[\"ORDER\"]'");
                    s.sql().update("""
                            INSERT INTO cim_store_connection(connection_no,entity_no,store_no,profile_no,account_no,
                              external_store_ref,channel_store_key,active_revision_no,status,identity_receipt_ref,
                              identity_verified_at,identity_valid_until)
                            SELECT 'CON2',entity_no,'S2',profile_no,account_no,'REMOTE2',?,'CR2',status,
                              identity_receipt_ref,identity_verified_at,identity_valid_until FROM cim_store_connection
                            """, "e".repeat(64));
                    assertThat(service.receive("TEST", "APP", original).status()).isEqualTo(200);
                    gateway.store = "REMOTE2";
                    assertThat(service.receive("TEST", "APP", original).status()).isEqualTo(200);
                    assertThat(s.sql().queryForList(
                            "select store_no from cim_inbound_event order by store_no", String.class))
                            .containsExactly("S", "S2");
                    s.sql().update("UPDATE cim_authorization_revision SET status='REVOKED'");
                    s.context().getBean(ChannelInboundServiceImpl.class).recoverDue(2);
                    assertThat(s.sql().queryForObject(
                            "select attempt_no from cim_inbound_event where store_no='S'", Long.class)).isZero();
                });
    }

    @Test
    void incompleteOriginalEvidenceWaitsWithoutCreatingAnOrder() {
        var gateway = new ChannelOrderMaintenanceTest.Gateway() {
            @Override
            public Snapshot readOrder(Query query) {
                throw new ChannelOrderGateway.EvidencePending();
            }
        };
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelOrderGateway.class, () -> gateway),
                s -> {
                    var service = s.context().getBean(ChannelOrderServiceImpl.class);
                    var message = new ChannelInboundPersistenceTest().message("original");
                    var event = new ChannelInboundHandler.Event("EVENT", "E", "S", "CON", "CR", "PP",
                            "REMOTE_ACCOUNT", "REMOTE_STORE", "ORDER_CREATED", "REF", "ORDER", null,
                            message.receivedAt(), "AUTH", "vault:ref", "proof", message.bytes());
                    assertThat(service.handle(event).outcome()).isEqualTo(ChannelInboundHandler.Outcome.WAITING_OWNER);
                    assertThat(s.sql().queryForObject("select count(*) from cim_order_link", Long.class)).isZero();
                });
    }

    @Test
    void definiteAuthorizationDenialReleasesTheAccount() {
        var gateway = new ChannelAuthorizationTest.Gateway() {
            public Grant exchange(AuthorizationContext request, String code) {
                throw new AuthorizationDeclined();
            }
        };
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelAuthorizationGateway.class, () -> gateway),
                s -> {
                    var service = s.context().getBean(ChannelAuthorizationServiceImpl.class);
                    service.authorize("E", "ACC", "A", new AuthorizeChannelAccountReq(0L, "B_APP"), "start");
                    var result = service.completeAuthorization("TEST", gateway.context.state(), "code", null);
                    assertThat(result.status()).isEqualTo("REJECTED");
                    assertThat(s.sql().queryForObject("select active_operation_no from cim_account", String.class))
                            .isNull();
                });
    }

    @Test
    void installedProtocolStartsPlannedAndCannotReactivateAPausedProfile() {
        var definition = new ChannelProductProfilePort.Definition("C2", "OTHER", "DELIVERY", "TW", "OTHER_V1",
                "{\"mock\":false}", 1, "OTHER:TW", false, false);
        var registration = new ChannelProductProfilePort.Registration(definition, "Other");
        var protocol = new ChannelProductProfilePort() {
            public String profileNo() { return "C2"; }
            public Registration registration() { return registration; }
            public Proof verifyDefinition(Definition value) {
                var now = Instant.now();
                return new Proof(Status.VERIFIED, value, now, now.plusSeconds(20), "proof");
            }
        };
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelProductProfilePort.class, () -> protocol),
                s -> {
                    s.sql().execute("ALTER TABLE cim_product_profile ALTER COLUMN capability_definition VARCHAR(8192)");
                    var service = s.context().getBean(ProviderServiceImpl.class);
                    var row = service.registerInstalled(registration, "test-install");
                    assertThat(row.status()).isEqualTo("PLANNED");
                    var verified = service.saveProfile("C2", "OPS",
                            new SaveProductProfileReq(row.version(), "VERIFIED", "approved"), "approve");
                    service.saveProfile("C2", "OPS",
                            new SaveProductProfileReq(verified.version(), "SUSPENDED", "maintenance"), "suspend");
                    assertThat(service.registerInstalled(registration, "second").status()).isEqualTo("SUSPENDED");
                    assertThat(s.sql().queryForObject("select count(*) from cim_provider", Integer.class)).isEqualTo(2);
                });
    }

    @Test
    void deprovisioningStopsSubsequentOrdersWithoutRemovingHistory() {
        var gateway = new Shared();
        gateway.type = "STORE_DEPROVISIONED";
        new CatalogSynchronizationTest().runWith(
                r -> r.withBean(ChannelInboundGateway.class, () -> gateway),
                s -> {
                    var service = s.context().getBean(ChannelInboundService.class);
                    var original = new ChannelInboundPersistenceTest().message("original");
                    assertThat(service.receive("TEST", "APP", original).status()).isEqualTo(200);
                    assertThat(s.sql().queryForObject("select status from cim_store_connection", String.class))
                            .isEqualTo("SUSPENDED");
                    assertThat(s.sql().queryForObject("select count(*) from cim_inbound_receipt", Integer.class))
                            .isEqualTo(1);
                    assertThat(service.receive("TEST", "APP", original).status()).isEqualTo(200);
                    assertThat(s.sql().queryForObject(
                            "select count(*) from cim_inbound_receipt where classification='DUPLICATE'", Integer.class))
                            .isEqualTo(1);
                    gateway.type = "ORDER_CREATED";
                    assertThatThrownBy(() -> service.receive("TEST", "APP", original)).isInstanceOf(BizException.class);
                });
    }
}
