package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.auth.store.SessionDao;
import ai.neargo.auth.store.TokenHash;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class DbMpSessionServiceTest {
    @Test
    void restrictsIdentityToTheActiveConsumerSessionAndClearsOnlyTheRequestedScope() {
        var jdbc = JdbcClient.create(new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.sql("""
                CREATE TABLE usr_session (
                    token_hash CHAR(64) PRIMARY KEY, user_no VARCHAR(32), subject_kind VARCHAR(8),
                    issued_at TIMESTAMP, last_seen_at TIMESTAMP, expires_at TIMESTAMP,
                    revoked_at TIMESTAMP, openid VARCHAR(64))
                """).update();
        var rows = new SessionDao(jdbc, SessionProfiles.CONSUMER);
        var now = LocalDateTime.now();
        for (String token : new String[] {"first", "second", "expired", "revoked", "merchant", "another"}) {
            rows.insert(TokenHash.of(token), token.equals("another") ? "U2" : "U1",
                    token.equals("merchant") ? "MCH" : "USR", now.minusDays(2),
                    token.equals("expired") ? now.minusDays(1) : now.plusDays(1));
        }
        jdbc.sql("UPDATE usr_session SET revoked_at=? WHERE token_hash=?")
                .params(now, TokenHash.of("revoked")).update();
        var service = new DbMpSessionService(jdbc);
        for (String token : new String[] {"expired", "revoked", "merchant", "another"}) {
            assertThatThrownBy(() -> service.record(token, "U1", "WX")).isInstanceOf(IllegalStateException.class);
            assertThat(service.openid(token, "U1")).isEmpty();
        }
        service.record("first", "U1", "WX1");
        service.record("second", "U1", "WX2");
        service.record("another", "U2", "WX3");
        assertThat(service.openid("first", "U2")).isEmpty();
        assertThat(service.openid("first", "U1")).contains("WX1");
        service.remove("first");
        assertThat(service.openid("first", "U1")).isEmpty();
        assertThat(service.openid("second", "U1")).contains("WX2");
        service.removeUser("U1");
        assertThat(service.openid("second", "U1")).isEmpty();
        assertThat(service.openid("another", "U2")).contains("WX3");
    }
}
