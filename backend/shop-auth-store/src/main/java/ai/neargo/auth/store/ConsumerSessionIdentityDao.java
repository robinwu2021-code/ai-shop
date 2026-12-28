package ai.neargo.auth.store;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 消费者会话专有的微信付款身份。只在所属账号的有效会话上绑定和读取。 */
public final class ConsumerSessionIdentityDao {
    private static final String ACTIVE = """
            WHERE token_hash=? AND user_no=? AND subject_kind='USR'
              AND revoked_at IS NULL AND expires_at>?
            """;

    private final JdbcClient jdbc;

    public ConsumerSessionIdentityDao(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void bind(String tokenHash, String userNo, String openid, LocalDateTime now) {
        int matched = jdbc.sql("UPDATE usr_session SET openid=? " + ACTIVE)
                .params(openid, tokenHash, userNo, now).update();
        if (matched != 1) {
            throw new IllegalStateException("Mini-program identity has no active consumer session");
        }
    }

    public Optional<String> find(String tokenHash, String userNo, LocalDateTime now) {
        return jdbc.sql("SELECT openid FROM usr_session " + ACTIVE + " AND openid IS NOT NULL")
                .params(tokenHash, userNo, now).query(String.class).optional();
    }

    public void clearToken(String tokenHash) {
        jdbc.sql("UPDATE usr_session SET openid=NULL WHERE token_hash=? AND subject_kind='USR' AND openid IS NOT NULL")
                .param(tokenHash).update();
    }

    public void clearUser(String userNo) {
        jdbc.sql("UPDATE usr_session SET openid=NULL WHERE user_no=? AND subject_kind='USR' AND openid IS NOT NULL")
                .param(userNo).update();
    }
}
