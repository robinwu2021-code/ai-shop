package ai.neargo.shop.config;

import ai.neargo.auth.store.ConsumerSessionIdentityDao;
import ai.neargo.auth.store.TokenHash;
import ai.neargo.shop.user.service.MpSessionService;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Stores the server-verified WeChat payer identity on the C-end session. */
final class DbMpSessionService implements MpSessionService {
    private final ConsumerSessionIdentityDao identities;

    DbMpSessionService(JdbcClient jdbc) {
        this.identities = new ConsumerSessionIdentityDao(jdbc);
    }

    @Override
    public void record(String token, String userNo, String openid) {
        if (openid == null || openid.isBlank()) {
            return;
        }
        identities.bind(TokenHash.of(token), userNo, openid, LocalDateTime.now());
    }

    @Override
    public Optional<String> openid(String token, String userNo) {
        if (token == null || userNo == null) {
            return Optional.empty();
        }
        return identities.find(TokenHash.of(token), userNo, LocalDateTime.now());
    }

    @Override
    public void remove(String token) {
        identities.clearToken(TokenHash.of(token));
    }

    @Override
    public void removeUser(String userNo) {
        identities.clearUser(userNo);
    }
}
