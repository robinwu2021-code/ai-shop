package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.member.config.MemberGuestCrypto;
import ai.neargo.shop.spi.member.GuestRegistrationPort.RegisterCommand;
import ai.neargo.shop.spi.member.GuestRegistrationPort.Scope;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExistingMemberGuestRegistrationTest {
    private static final Scope SCOPE = new Scope("ENTITY", "STORE",
            new DelegatedIdentity("MAIN", "MERCHANT", "MCH", "MANAGER"));
    private static final RegisterCommand REQUEST = new RegisterCommand(null, "QA", true, "register-once");
    private JdbcTemplate jdbc;
    private JdbcTemplate admin;
    private String platformSchema;
    private String memberSchema;
    private TransactionTemplate tx;
    private ExistingMemberGuestRegistration guests;

    @BeforeEach
    void setup() throws Exception {
        String instance = UUID.randomUUID().toString().replace("-", "");
        String mysql = System.getProperty("member.guest.compat.test.native-url");
        DriverManagerDataSource source;
        if (mysql == null) {
            source = new DriverManagerDataSource("jdbc:h2:mem:guest_" + instance
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            memberSchema = "n_member";
            new JdbcTemplate(source).execute("CREATE SCHEMA " + memberSchema);
        } else {
            if (!mysql.startsWith("jdbc:mysql://127.0.0.1:") || !mysql.contains("/mysql?")) {
                throw new IllegalArgumentException("Use an isolated loopback test database");
            }
            admin = new JdbcTemplate(new DriverManagerDataSource(mysql, "root", ""));
            platformSchema = "guest_platform_" + instance;
            memberSchema = "guest_member_" + instance;
            admin.execute("CREATE SCHEMA " + platformSchema);
            admin.execute("CREATE SCHEMA " + memberSchema);
            source = new DriverManagerDataSource(mysql.replace("/mysql?", "/" + platformSchema + "?"), "root", "");
        }
        jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE %s.mbr_guest_registration (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32), entity_no VARCHAR(32),
                  store_no VARCHAR(32), guest_no VARCHAR(32), actor_no VARCHAR(32), actor_realm VARCHAR(16),
                  actor_kind VARCHAR(8), contact_cipher TEXT, display_name VARCHAR(80), claim_token_hash CHAR(64),
                  state VARCHAR(10), claimed_user_no VARCHAR(32), claimed_at TIMESTAMP, claim_revision BIGINT,
                  claim_actor_no VARCHAR(32), claim_actor_realm VARCHAR(16), claim_actor_kind VARCHAR(8),
                  deleted INT DEFAULT 0, version INT, created_at TIMESTAMP, created_by VARCHAR(32),
                  updated_at TIMESTAMP, updated_by VARCHAR(32), UNIQUE(tenant_no,guest_no))
                """.formatted(memberSchema));
        jdbc.execute("""
                CREATE TABLE sys_idempotent (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, idem_key VARCHAR(128), endpoint VARCHAR(128),
                  user_no VARCHAR(64), result_json TEXT, created_at TIMESTAMP, expire_at TIMESTAMP,
                  request_hash VARCHAR(64), UNIQUE(idem_key,endpoint))
                """);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SysIdempotentMapper.class);
        var sessions = new MybatisSqlSessionFactoryBean();
        sessions.setDataSource(source);
        sessions.setConfiguration(config);
        var mapper = new SqlSessionTemplate(sessions.getObject()).getMapper(SysIdempotentMapper.class);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var receipts = new RequestIdempotencyPortImpl(mapper, JsonMapper.builder().build());
        guests = new ExistingMemberGuestRegistration(source, receipts,
                new MemberGuestCrypto(Base64.getEncoder().encodeToString(new byte[32])), memberSchema);
    }

    @AfterEach
    void removeNativeFixtures() {
        if (admin != null) {
            admin.execute("DROP SCHEMA IF EXISTS " + memberSchema);
            admin.execute("DROP SCHEMA IF EXISTS " + platformSchema);
        }
    }

    @Test
    void registersWithoutContactAndReplaysItsOriginalEncryptedCredential() {
        var first = tx.execute(s -> guests.register(SCOPE, REQUEST, "aa"));
        assertEquals(first, tx.execute(s -> guests.register(SCOPE, REQUEST, "aa")));
        assertThrows(BizException.class, () -> tx.execute(s -> guests.register(SCOPE, REQUEST, "bb")));
        assertEquals(1, count());
        assertEquals(MemberGuestCrypto.hash(first.claimToken()),
                tx.execute(s -> guests.guest(SCOPE, first.guestNo(), false)).getClaimTokenHash());
        var other = new Scope(SCOPE.entityNo(), "OTHER", SCOPE.identity());
        assertThrows(BizException.class, () -> tx.execute(s -> guests.guest(other, first.guestNo(), false)));
        assertFalse(jdbc.queryForObject("SELECT result_json FROM sys_idempotent", String.class)
                .contains(first.claimToken()));
    }

    @Test
    void rollbackRestoresBothRegistrationAndReceipt() {
        tx.executeWithoutResult(s -> {
            guests.register(SCOPE, REQUEST, "aa");
            s.setRollbackOnly();
        });
        assertEquals(0, count());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class));
        tx.execute(s -> guests.register(SCOPE, REQUEST, "aa"));
        assertEquals(1, count());
    }

    @Test
    void claimUsesTheOriginalReceiptAndRejectsAnotherKey() {
        var registration = tx.execute(s -> guests.register(SCOPE, REQUEST, "aa"));
        var first = tx.execute(s -> guests.claim(SCOPE, registration.guestNo(), registration.claimToken(), "CUSTOMER", "claim-a", "bb"));
        assertEquals(first, tx.execute(s -> guests.claim(SCOPE, registration.guestNo(), registration.claimToken(), "CUSTOMER", "claim-a", "bb")));
        assertEquals(2, first.revision());
        assertThrows(BizException.class, () -> tx.execute(s ->
                guests.claim(SCOPE, registration.guestNo(), registration.claimToken(), "CUSTOMER", "claim-b", "bb")));
        assertTrue(tx.execute(s -> guests.currentClaims("MAIN", "CUSTOMER")).stream()
                .anyMatch(row -> registration.guestNo().equals(row.getGuestNo())));
    }

    @Test
    void existingDigestCanBeVerifiedWithoutReissuingAnUnknownCredential() {
        String token = MemberGuestCrypto.token();
        jdbc.update("""
                INSERT INTO %s.mbr_guest_registration
                (tenant_no,entity_no,store_no,guest_no,claim_token_hash,state,version)
                VALUES ('MAIN','ENTITY','STORE','IMPORTED',?,'REGISTERED',1)
                """.formatted(memberSchema), MemberGuestCrypto.hash(token));
        var row = tx.execute(s -> guests.guest(SCOPE, "IMPORTED", false));
        MemberGuestRegistrationServiceImpl.verifyToken(row, token);
        assertThrows(BizException.class, () -> tx.execute(s ->
                guests.claim(SCOPE, "IMPORTED", MemberGuestCrypto.token(), "CUSTOMER", "claim-b", "bb")));
        assertEquals("REGISTERED", tx.execute(s -> guests.guest(SCOPE, "IMPORTED", false)).getState());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class));
    }

    private int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + memberSchema + ".mbr_guest_registration", Integer.class);
    }
}
