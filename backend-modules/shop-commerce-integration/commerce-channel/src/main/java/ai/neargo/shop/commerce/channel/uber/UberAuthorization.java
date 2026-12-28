package ai.neargo.shop.commerce.channel.uber;

import static java.nio.charset.StandardCharsets.UTF_8;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway;
import ai.neargo.shop.spi.commerce.ChannelConnectionIdentityProvider;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.BooleanNode;

import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 每个试点账号只授权一个 Uber 门店。应用令牌覆盖多店，故连接和撤销都需复核原账号在 Uber 的绑定。 */
final class UberAuthorization implements ChannelAuthorizationGateway, ChannelConnectionIdentityProvider {
    private static final String STORES = "/v1/eats/stores";
    private static final String REF = "UBER:";
    private final String profile;
    private final String provider;
    private final String namespace;
    private final String callback;
    private final String target;
    private final UberHttp http;
    private final SecretVault vault;

    UberAuthorization(String profile, String provider, String namespace, String callbackUri, String returnTargetCode,
            UberHttp http, SecretVault vault) {
        URI uri = URI.create(callbackUri);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null || returnTargetCode.isBlank()) {
            throw new IllegalArgumentException("Invalid Uber OAuth callback configuration");
        }
        this.profile = profile;
        this.provider = provider;
        this.namespace = namespace;
        this.callback = callbackUri;
        this.target = returnTargetCode;
        this.http = http;
        this.vault = vault;
    }

    @Override
    public String profileNo() {
        return profile;
    }

    @Override
    public Set<String> returnTargetCodes() {
        return Set.of(target);
    }

    @Override
    public Set<String> authorizationOrigins() {
        return Set.of(http.origin);
    }

    @Override
    public Set<String> callbackUris() {
        return Set.of(callback);
    }

    private void requireContext(AuthorizationContext ctx) {
        UberApi.requireUuid(ctx.externalAccountRef());
        if (!profile.equals(ctx.profileNo()) || !target.equals(ctx.returnTargetCode())) {
            throw new IllegalArgumentException("Mismatched Uber authorization");
        }
    }

    @Override
    public Start begin(AuthorizationContext ctx) {
        requireContext(ctx);
        String url = http.origin + "/oauth/v2/authorize?response_type=code&client_id="
                + UberHttp.encode(http.managerClientId())
                + "&redirect_uri=" + UberHttp.encode(callback) + "&scope=" + UberHttp.PROVISIONING
                + "&state=" + UberHttp.encode(ctx.state());
        return new Start(url, "UBER:START:" + ctx.operationNo());
    }

    @Override
    public Grant exchange(AuthorizationContext ctx, String code) {
        requireContext(ctx);
        var token = http.exchange(code, callback);
        String store = ctx.externalAccountRef();
        String key = binding(ctx.entityNo(), ctx.accountNo(), store);
        var current = listedStore(token.access(), store);
        var prior = current.path("integrator_store_id").stringValue(null);
        if ((current.hasNonNull("integrator_store_id") && prior == null)
                || (prior != null && !prior.isEmpty() && !key.equals(prior))) {
            throw new AuthorizationDeclined();
        }
        var credential = seal(key, token);
        if (!key.equals(prior) || !BooleanNode.TRUE.equals(current.path("integration_enabled"))) {
            // 只开通应用，不申请接管其他应用的订单管理权。
            var activated = http.provision("POST", pos(store) + "?integrator_store_id=" + key,
                    token.access(), Map.of());
            if (activated.status() != 200 && activated.status() != 201 && activated.status() != 204) {
                throw new IllegalStateException("Unconfirmed Uber activation");
            }
        }
        var data = details(store);
        if (!matches(data, store, key)) {
            throw new IllegalStateException("Uber store activation not verified");
        }
        var scopes = new HashSet<>(Set.of("CATALOG"));
        if (http.managerClientId().equals(data.path("order_manager_client_id").stringValue(null))
                && (!data.hasNonNull("is_order_manager_pending")
                        || BooleanNode.FALSE.equals(data.path("is_order_manager_pending")))
                && http.hasScope("eats.order")) {
            scopes.add("ORDER");
        }
        if (http.hasScope("eats.store.status.write")) {
            scopes.add("AVAILABILITY");
        }
        return new Grant(store, credential, Set.copyOf(scopes), Instant.now(), token.expiresAt(),
                "UBER:GRANT:" + PricingSnapshotHash.of(List.of(ctx.operationNo(), key, data)));
    }

    private JsonNode listedStore(String access, String store) {
        // 授权回调持有 90s 租约；单次请求上限 5s，限定分页后仍需为开通、读回及权限核验预留时间。
        String path = STORES;
        Set<String> seen = new HashSet<>();
        for (int page = 0; page < 8; page++) {
            var result = http.provision("GET", path, access, null);
            if (result.status() != 200 || !result.body().path("stores").isArray()) {
                break;
            }
            for (var entry : result.body().path("stores")) {
                if (store.equals(entry.path("store_id").stringValue(null))
                        && "TW".equals(entry.path("location").path("country").stringValue(null))) {
                    return entry.path("pos_data");
                }
            }
            var next = result.body().path("next_key").stringValue(null);
            if (next == null || next.isEmpty()) throw new AuthorizationDeclined();
            if (!seen.add(next)) break;
            path = STORES + "?start_key=" + UberHttp.encode(next);
        }
        throw new IllegalStateException("Uber merchant store not verified");
    }

    @Override
    public AuthorizationRecovery queryAuthorization(AuthorizationQuery query, Instant expiresAt) {
        // begin 只生成本地链接。超时且从未消费 state 时，没有可待确认的平台写入。
        if (profile.equals(query.profileNo()) && target.equals(query.returnTargetCode())
                && !query.callbackConsumed() && expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            return new AuthorizationRecovery(query, RecoveryStatus.TERMINAL_FAILED, null, null,
                    "UBER:UNUSED:" + PricingSnapshotHash.of(List.of(query, expiresAt)));
        }
        return ChannelAuthorizationGateway.super.queryAuthorization(query);
    }

    @Override
    public RevocationRecovery queryRevocation(RevocationContext ctx) {
        String store = UberApi.requireUuid(ctx.externalAccountRef());
        if (!profile.equals(ctx.profileNo())) throw new IllegalArgumentException("Wrong Uber profile");
        var data = details(store);
        if (store.equals(data.path("store_id").stringValue(null))
                && BooleanNode.FALSE.equals(data.path("integration_enabled"))
                && binding(ctx.entityNo(), ctx.accountNo(), store)
                        .equals(data.path("integrator_store_id").stringValue(null))) {
            String receipt = "UBER:DISABLED:" + PricingSnapshotHash.of(List.of(ctx.operationNo(), data));
            return new RevocationRecovery(ctx, RecoveryStatus.FOUND, new Revocation(true, receipt), receipt);
        }
        return ChannelAuthorizationGateway.super.queryRevocation(ctx);
    }

    @Override
    public Proof verify(Identity identity) {
        String store = identity.externalStoreRef();
        if (!profile.equals(identity.profileNo()) || !namespace.equals(identity.identityNamespace())
                || identity.accountScoped() || !identity.externalAccountRef().equals(store)) {
            return new Proof(Status.UNSUPPORTED, identity, null, null, null);
        }
        var data = details(UberApi.requireUuid(store));
        if (!matches(data, store, binding(identity.entityNo(), identity.accountNo(), store))) {
            return new Proof(Status.UNKNOWN, identity, null, null, null);
        }
        Instant now = Instant.now();
        String receipt = "UBER:STORE:" + PricingSnapshotHash.of(List.of(identity, data));
        return new Proof(Status.VERIFIED, identity, receipt, now, now.plusSeconds(300));
    }

    private String binding(String entity, String account, String store) {
        return PricingSnapshotHash.of(List.of(provider, profile, namespace, http.origin, http.managerClientId(),
                entity, account, store));
    }

    private static String pos(String store) {
        return STORES + "/" + store + "/pos_data";
    }

    private JsonNode details(String store) {
        var reply = http.request("GET", pos(store), "eats.store", null);
        if (reply.status() != 200) {
            throw new IllegalStateException("Uber integration unavailable");
        }
        return reply.body();
    }

    private static boolean matches(JsonNode data, String store, String key) {
        return store.equals(data.path("store_id").stringValue(null))
                && BooleanNode.TRUE.equals(data.path("integration_enabled"))
                && key.equals(data.path("integrator_store_id").stringValue(null));
    }

    private String seal(String key, UberHttp.Token token) {
        var owner = new KeyOwner(SecretNamespace.PLATFORM, "UBER_POS_GRANT", Long.parseLong(key.substring(0, 15), 16));
        byte[] bytes = (key + "\n" + token.expiresAt().getEpochSecond() + "\n" + token.access()).getBytes(UTF_8);
        try {
            return REF + vault.seal(owner, bytes).blobId();
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    @Override
    public Revocation revoke(RevocationContext ctx) {
        String store = UberApi.requireUuid(ctx.externalAccountRef());
        String key = binding(ctx.entityNo(), ctx.accountNo(), store);
        if (!profile.equals(ctx.profileNo()) || !ctx.credentialRef().startsWith(REF)) {
            throw new IllegalArgumentException("Wrong Uber grant");
        }
        var ref = new SecretRef(Long.parseLong(ctx.credentialRef().substring(REF.length())));
        byte[] bytes = vault.open(SecretNamespace.PLATFORM, ref);
        try {
            String[] parts = new String(bytes, UTF_8).split("\n", 3);
            if (parts.length != 3 || !key.equals(parts[0])) {
                throw new IllegalArgumentException("Mismatched Uber credential");
            }
            if (Long.parseLong(parts[1]) <= Instant.now().getEpochSecond() || !matches(details(store), store, key)) {
                return new Revocation(false, null);
            }
            var result = http.provision("DELETE", pos(store), parts[2], null);
            return result.status() == 204 || result.status() == 200
                    ? new Revocation(true, "UBER:REVOKED:" + ctx.operationNo())
                    : new Revocation(false, null);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
