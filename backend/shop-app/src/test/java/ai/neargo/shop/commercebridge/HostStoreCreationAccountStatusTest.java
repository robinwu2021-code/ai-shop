package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.service.StoreAdminService;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * #67：建店时对店主帐号的校验（自助建店、运营代建两处 SQL）与登录同一口径 ——
 * 店主是商家全局登录人（TDD-商家端独立登录与员工帐号）：ACTIVE 能建店，DISABLED（停用、注销）不能。跑在测试专用 MySQL 上（{@code SHOP_TEST_DB=mysql}）。
 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "mysql")
class HostStoreCreationAccountStatusTest {
    private static final List<String> USABLE = List.of("ACTIVE");
    private static final List<String> UNUSABLE = List.of("DISABLED");

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static final String SERVER =
            env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499"));
    private static final String USER = env("SHOP_TEST_MYSQL_USER", "root");
    private static final String PASSWORD = env("SHOP_TEST_MYSQL_PASSWORD", "shoptest");
    private static final String DB = "shopt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

    private static JdbcTemplate jdbc;
    private static TransactionTemplate tx;
    private static HostStoreCreationAuthority authority;

    private static String url(String db) {
        return SERVER + "/" + db + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    }

    @BeforeAll
    static void schema() throws Exception {
        try (Connection admin = DriverManager.getConnection(url(""), USER, PASSWORD)) {
            admin.createStatement().execute("CREATE DATABASE `" + DB + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        try (Connection c = DriverManager.getConnection(url(DB), USER, PASSWORD)) {
            ScriptUtils.executeSqlScript(c, new EncodedResource(new ClassPathResource("schema-mysql-test.sql"),
                    StandardCharsets.UTF_8), false, false, "--", "$$", "/*", "*/");
        }
        var ds = new DriverManagerDataSource(url(DB), USER, PASSWORD);
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var perms = mock(PermChecker.class);
        when(perms.can(anyString())).thenReturn(true);
        authority = new HostStoreCreationAuthority(ds, perms);
        jdbc.update("INSERT INTO mch_login(tenant_no,login_no,status,origin,created_at,updated_at)"
                + " VALUES('MAIN','U67','ACTIVE','SIGNUP',NOW(),NOW())");
        jdbc.update("INSERT INTO ops_staff(tenant_no,staff_no,username,password,status) VALUES('MAIN','OPS67','ops67','x','ACTIVE')");
        jdbc.update("INSERT INTO mch_entity(tenant_no,entity_no,name,market,owner_login_no,created_at,updated_at)"
                + " VALUES('MAIN','E67','entity','TW','U67',NOW(),NOW())");
        jdbc.update("INSERT INTO mch_account(tenant_no,mch_account_no,login_no,entity_no,is_owner,status,created_at,updated_at)"
                + " VALUES('MAIN','MA67','U67','E67',1,'ACTIVE',NOW(),NOW())");
        jdbc.update("INSERT INTO mch_store(tenant_no,store_no,entity_no,name,commerce_model,business_type_code,created_at,updated_at)"
                + " VALUES('MAIN','S67','E67','store','STORE_V1','RETAIL',NOW(),NOW())");
    }

    @AfterAll
    static void drop() throws Exception {
        try (Connection admin = DriverManager.getConnection(url(""), USER, PASSWORD)) {
            admin.createStatement().execute("DROP DATABASE IF EXISTS `" + DB + "`");
        }
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private static void login(LoginUser user) {
        var auth = new UsernamePasswordAuthenticationToken(user, null, List.of());
        auth.setDetails("token-" + user.userNo());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static void status(String status) {
        jdbc.update("UPDATE mch_login SET status=? WHERE login_no='U67'", status);
    }

    private static void inTx(Runnable work) {
        tx.executeWithoutResult(s -> work.run());
    }

    private static void forbidden(String status, Runnable work) {
        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(BizException.class, () -> inTx(work), status).errorCode(), status);
    }

    @Test
    void selfServiceOwnerUsesTheSharedAccountStatusRule() {
        login(LoginUser.merchantByUser("U67", "owner"));
        for (String s : USABLE) {
            status(s);
            inTx(() -> assertEquals("U67", authority.lockCreator(null).principalNo()));
        }
        for (String s : UNUSABLE) {
            status(s);
            forbidden(s, () -> authority.lockCreator(null));
        }
    }

    @Test
    void operatorCreationForAnOwnerUsesTheSharedAccountStatusRule() {
        login(LoginUser.operator("OPS67", "ops", List.of("SUPER_ADMIN"), List.of()));
        for (String s : USABLE) {
            status(s);
            inTx(() -> assertEquals("OPS67", authority.lockCreator("U67").principalNo()));
        }
        for (String s : UNUSABLE) {
            status(s);
            forbidden(s, () -> authority.lockCreator("U67"));
        }
    }

    /** 同一操作号重放得到同一家分店；内容变了拒绝；建店回滚则防重记录一起回滚。 */
    @Test
    void branchRequestIsReservedOnceInTheHostTransaction() {
        login(LoginUser.merchantByUser("U67", "owner"));
        status("ACTIVE");
        var command = new StoreAdminService.CreateCommand("branch", null, "RETAIL", "OP67", List.of());
        assertThrows(IllegalStateException.class, () -> inTx(() -> {
            assertEquals(Optional.empty(), authority.reserveBranch(authority.lockCreator(null), "E67", command, "B0"));
            throw new IllegalStateException("store insert failed");
        }));
        inTx(() -> assertEquals(Optional.empty(),
                authority.reserveBranch(authority.lockCreator(null), "E67", command, "B1")));
        inTx(() -> assertEquals(Optional.of("B1"),
                authority.reserveBranch(authority.lockCreator(null), "E67", command, "B2")));
        var changed = new StoreAdminService.CreateCommand("other", null, "RETAIL", "OP67", List.of());
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class, () -> inTx(() ->
                authority.reserveBranch(authority.lockCreator(null), "E67", changed, "B3"))).errorCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM commerce_event_inbox", Integer.class));
    }
}
