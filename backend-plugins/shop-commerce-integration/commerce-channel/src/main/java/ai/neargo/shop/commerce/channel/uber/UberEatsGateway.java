package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Kind;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.StoreMode;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway;
import ai.neargo.shop.spi.commerce.ChannelOrderCancellationGateway;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway;
import ai.neargo.shop.spi.commerce.ChannelProductProfilePort;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway;

import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Set;

/** 每个环境注册一个协议。门店决定业务归属，回调和业务请求不能指定下游服务器。 */
final class UberEatsGateway implements ChannelCatalogGateway, ChannelResourceIdentityGateway,
        ChannelOrderCancellationGateway, ChannelInboundGateway.Application, ChannelAvailabilityGateway,
        ChannelProductProfilePort {
    static final String PROVIDER = "UBER";
    private static final String DEFINITION = """
            {"mock":false,"capabilities":["AUTHORIZATION","CATALOG","ORDER","AVAILABILITY"],
             "documentSchemas":[3],"orderRequiresPaymentEvidence":true}
            """;
    private final ObjectMapper json;
    private final Registration registration;
    private final ApplicationEndpoint endpoint;
    private final UberWebhook webhook;
    private final UberCatalog catalog;
    private final UberAvailability availability;
    private final UberOrders orders;

    UberEatsGateway(boolean sandbox, String endpointNo, UberWebhook webhook, UberApi api,
            ObjectMapper json, UberOrderPaymentEvidence payment) {
        if (!endpointNo.matches("[A-Za-z0-9_-]{1,32}")) {
            throw new IllegalArgumentException("Invalid channel endpoint");
        }
        this.json = json;
        String env = sandbox ? "SANDBOX" : "PRODUCTION";
        String profile = "UBER_EATS_TW_" + env;
        var definition = new Definition(profile, PROVIDER, "DELIVERY", "TW", "EATS_V2_" + env,
                DEFINITION, 1, "UBER:TW:" + env, false, false);
        registration = new Registration(definition, "Uber Eats");
        endpoint = new ApplicationEndpoint(PROVIDER, endpointNo);
        this.webhook = webhook;
        catalog = new UberCatalog(profile, api, json);
        availability = new UberAvailability(profile, api);
        orders = payment == null ? null : new UberOrders(profile, api, json, payment);
    }

    @Override
    public String profileNo() {
        return registration.definition().profileNo();
    }

    @Override
    public Set<Capability> capabilities() {
        return orders == null
                ? Set.of(Capability.AUTHORIZATION, Capability.CATALOG, Capability.AVAILABILITY)
                : Set.of(Capability.AUTHORIZATION, Capability.CATALOG, Capability.ORDER, Capability.AVAILABILITY);
    }

    @Override
    public Registration registration() {
        return registration;
    }

    @Override
    public ChannelProductProfilePort.Proof verifyDefinition(Definition value) {
        var expected = registration.definition();
        boolean verified = value != null && expected.profileNo().equals(value.profileNo())
                && expected.providerCode().equals(value.providerCode())
                && expected.productCode().equals(value.productCode()) && expected.market().equals(value.market())
                && expected.protocolCode().equals(value.protocolCode())
                && expected.identityNamespace().equals(value.identityNamespace())
                && value.identitySchemaVersion() == 1 && !value.accountScoped() && !value.mock()
                && json.readTree(DEFINITION).equals(json.readTree(value.capabilityDefinition()));
        var now = Instant.now();
        return new ChannelProductProfilePort.Proof(verified ? ChannelProductProfilePort.Status.VERIFIED
                : ChannelProductProfilePort.Status.UNSUPPORTED, value, now, now.plusSeconds(25),
                verified ? "UBER:PROFILE:" + PricingSnapshotHash.of(value) : null);
    }

    @Override
    public ApplicationEndpoint applicationEndpoint() {
        return endpoint;
    }

    @Override
    public String verifyStore(RawMessage raw) {
        return webhook.verifyStore(raw);
    }

    @Override
    public Verified verify(Endpoint connection, RawMessage raw) {
        if (!profileNo().equals(connection.profileNo())) throw new VerificationRejected();
        return webhook.verify(connection, raw);
    }

    @Override
    public Ack acknowledge(Verified event) {
        return new Ack(200, "text/plain", "");
    }

    @Override
    public boolean supportsQuery() {
        return catalog.supportsQuery();
    }

    @Override
    public boolean supportsDocumentSchema(int version) {
        return catalog.supportsDocumentSchema(version);
    }

    @Override
    public ChannelCatalogGateway.Result publish(ChannelCatalogGateway.Publication publication) {
        return catalog.publish(publication);
    }

    @Override
    public ChannelCatalogGateway.Result query(ChannelCatalogGateway.Publication publication, String task) {
        return catalog.query(publication, task);
    }

    @Override
    public ChannelResourceIdentityGateway.Proof query(ChannelResourceIdentityGateway.Query query) {
        return catalog.query(query);
    }

    @Override
    public boolean supportsAvailability(Kind kind) {
        return kind == Kind.STORE;
    }

    @Override
    public boolean supportsStoreMode(StoreMode mode) {
        return mode == StoreMode.ACCEPTING_ORDERS;
    }

    @Override
    public ChannelAvailabilityGateway.Result publishAvailability(ChannelAvailabilityGateway.Publication p) {
        return availability.publish(p);
    }

    @Override
    public ChannelAvailabilityGateway.Result queryAvailability(ChannelAvailabilityGateway.Publication p) {
        return availability.query(p);
    }

    @Override
    public boolean supportsAutomaticAcceptance() {
        return false;
    }

    @Override
    public boolean supportsDecision(Fulfillment fulfillment, Action action) {
        return orders != null && orders.supportsDecision(fulfillment, action);
    }

    private UberOrders orders() {
        if (orders == null) throw new IllegalStateException("Missing original channel payment evidence");
        return orders;
    }

    @Override
    public Snapshot readOrder(ChannelOrderGateway.Query query) {
        return orders().readOrder(query);
    }

    @Override
    public DecisionStatus cancel(ChannelOrderGateway.Query scope, String acceptanceOperationNo, String reasonCode) {
        return orders().cancel(scope, acceptanceOperationNo, reasonCode);
    }

    @Override
    public DecisionResult decide(Decision decision) {
        return orders().decide(decision);
    }

    @Override
    public DecisionResult queryDecision(Decision decision) {
        return orders().queryDecision(decision);
    }
}
