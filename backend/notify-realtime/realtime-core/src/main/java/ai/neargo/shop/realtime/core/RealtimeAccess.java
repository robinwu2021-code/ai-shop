package ai.neargo.shop.realtime.core;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.realtime.RealtimeAuthorizer;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeDeviceVerifier;
import ai.neargo.shop.realtime.RealtimeSessionVerifier;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 鉴权（TDD-实时通知模块SSE §2.9）：入口已由过滤链认过人、{@code @PreAuthorize} 认过 {@code biz:receive}；
 * 这里核端代码与设备、按业务归属域的 {@link RealtimeAuthorizer} 定能收哪些业务，并在兜底 tick 里重核。
 */
@Component
public class RealtimeAccess {

    private final RealtimeRegistry registry = RealtimeRegistry.standard();
    private final TokenStore tokens;
    private final BizIdentityResolver identities;
    private final Map<String, RealtimeAuthorizer> authorizers = new HashMap<>();
    private final ObjectProvider<RealtimeDeviceVerifier> devices;
    private final ObjectProvider<RealtimeSessionVerifier> sessions;

    @Autowired
    public RealtimeAccess(TokenStore tokens, BizIdentityResolver identities,
                          ObjectProvider<RealtimeAuthorizer> authorizers,
                          ObjectProvider<RealtimeDeviceVerifier> devices,
                          ObjectProvider<RealtimeSessionVerifier> sessions) {
        this.tokens = tokens;
        this.identities = identities;
        this.devices = devices;
        this.sessions = sessions;
        authorizers.orderedStream().forEach(a -> a.bizCodes().forEach(code -> {
            if (this.authorizers.putIfAbsent(code, a) != null)
                throw new IllegalStateException("two RealtimeAuthorizer beans claim " + code);
        }));
    }

    /** 建连：核端代码与设备，得出连接身份；不合格返回空（控制器回 403） */
    public Optional<RealtimeSubscriber> subscriber(LoginUser user, BizContext ctx, String clientCode,
                                                   String deviceNo) {
        String store = ctx.currentStoreNo();
        var client = registry.client(clientCode).orElse(null);
        if (store == null || !ctx.hasStoreAccess(store) || client == null
                || !RealtimeRegistry.ENTRY_BIZ.equals(client.entry()))
            return Optional.empty();
        if (client.device() != (deviceNo != null && !deviceNo.isBlank())) return Optional.empty();
        Set<String> stations = Set.of();
        if (client.device()) {
            var verifier = devices.getIfAvailable();
            if (verifier != null) {
                var verified = verifier.verify(ctx.merchantNo(), store, deviceNo, clientCode);
                if (verified.isEmpty()) return Optional.empty();
                stations = verified.get();
            }
        }
        return Optional.of(new RealtimeSubscriber(clientCode, ctx.merchantNo(), store, user.userNo(),
                client.device() ? deviceNo : null, stations));
    }

    /**
     * 顾客端建连与重核：端代码须是顾客入口的，会话由业务域核对（没有核对者一律不给）。
     * 核对者给出的身份端代码若与请求不一致按不通过处理。
     */
    public Optional<RealtimeSubscriber> customer(String clientCode, String sessionNo, String token,
                                                 String buyerUserNo) {
        var client = registry.client(clientCode).orElse(null);
        var verifier = sessions.getIfAvailable();
        if (client == null || !RealtimeRegistry.ENTRY_MP.equals(client.entry()) || verifier == null
                || sessionNo == null || sessionNo.isBlank() || token == null || token.isBlank())
            return Optional.empty();
        return verifier.verify(clientCode, sessionNo, token, buyerUserNo)
                .filter(s -> clientCode.equals(s.clientCode()) && s.deviceNo() == null);
    }

    /** 这条连接能收的业务 = 矩阵里这个端那一列 ∩ 请求的（只能收窄）∩ 归属域授权通过的 */
    public Set<String> grant(RealtimeSubscriber s, Collection<String> requested) {
        Set<String> out = new LinkedHashSet<>(registry.bizCodesFor(s.clientCode()));
        if (requested != null && !requested.isEmpty()) out.retainAll(Set.copyOf(requested));
        out.removeIf(code -> !allowed(s, code));
        return out;
    }

    private boolean allowed(RealtimeSubscriber s, String code) {
        var authorizer = authorizers.get(code);
        if (authorizer != null) return authorizer.allow(s, code);
        // 没有归属域授权者的业务一律不给；门店消息只要求登录本店，入口已核过
        return RealtimeBiz.STORE_MESSAGE.equals(code);
    }

    /**
     * 重核：会话还在、同一个人、店还能进、还有 biz:receive，设备仍在册在用；
     * 给出按现状重建的身份（厨显改订的工位从此生效），任一不过给空。
     */
    public Optional<RealtimeSubscriber> revalidate(LoginUser user, String bearer, RealtimeSubscriber s) {
        var session = tokens.get(bearer);
        if (session.isEmpty() || !session.get().user().equals(user)) return Optional.empty();
        BizContext ctx = identities.resolveStrict(user, s.storeNo());
        if (!s.entityNo().equals(ctx.merchantNo()) || !ctx.hasStoreAccess(s.storeNo())) return Optional.empty();
        BizContext store = ctx.withStore(s.storeNo());
        return store.can(BizPerms.RECEIVE) ? subscriber(user, store, s.clientCode(), s.deviceNo()) : Optional.empty();
    }

    List<String> authorizedCodes() {
        return List.copyOf(authorizers.keySet());
    }
}
