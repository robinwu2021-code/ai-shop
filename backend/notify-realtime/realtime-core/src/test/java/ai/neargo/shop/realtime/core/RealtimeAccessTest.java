package ai.neargo.shop.realtime.core;

import static ai.neargo.shop.realtime.core.RealtimeTestSupport.provider;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.user;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.realtime.RealtimeAuthorizer;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeDeviceVerifier;
import ai.neargo.shop.realtime.RealtimeSessionVerifier;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 店端重核：登录、门店之外，设备也按现状再核一次。 */
class RealtimeAccessTest {

    private final LoginUser user = user("U1");
    private boolean loggedIn = true;
    private Optional<Set<String>> device = Optional.of(Set.of("ST1"));

    private final TokenStore tokens = new TokenStore() {
        @Override public String issue(SessionData data) { throw new UnsupportedOperationException(); }
        @Override public Optional<SessionData> get(String token) {
            return loggedIn ? Optional.of(SessionData.of(user)) : Optional.empty();
        }
        @Override public void refresh(String token, SessionData data) { }
        @Override public void revoke(String token) { }
        @Override public int revokeUser(String userNo) { return 0; }
    };
    private final BizIdentityResolver identities = new BizIdentityResolver() {
        @Override public BizContext resolve(String userNo, String storeNo) { return BizContext.NONE; }
        @Override public BizContext resolveStrict(LoginUser who, String storeNo) {
            return new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", true, Map.of(), Map.of());
        }
    };
    private final RealtimeAccess access = new RealtimeAccess(tokens, identities,
            provider(RealtimeAuthorizer.class, null),
            provider(RealtimeDeviceVerifier.class, (entity, store, no, client) -> device),
            provider(RealtimeSessionVerifier.class, null));
    private final RealtimeSubscriber kds =
            new RealtimeSubscriber(RealtimeClients.KDS, "E1", "S1", "U1", "K1", Set.of("ST1"));

    @Test
    @DisplayName("厨显改订工位：重核给出新工位")
    void stationsFollowDevice() {
        device = Optional.of(Set.of("ST2"));
        assertThat(access.revalidate(user, "t", kds)).map(RealtimeSubscriber::stationNos).contains(Set.of("ST2"));
    }

    @Test
    @DisplayName("设备停用、登录失效：重核不过")
    void revokedDeviceOrLogin() {
        assertThat(access.revalidate(user, "t", kds)).isPresent();
        device = Optional.empty();
        assertThat(access.revalidate(user, "t", kds)).isEmpty();
        device = Optional.of(Set.of());
        loggedIn = false;
        assertThat(access.revalidate(user, "t", kds)).isEmpty();
    }
}
