package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceCredentialVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceSessionReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.RegisterDeviceReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.StaffPartyReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.VersionReq;
import ai.neargo.shop.food.mapper.DiningIdentityMappers.DeviceMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.impl.DiningIdentityServiceImpl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Actual primary persistence, generation/CAS, raw-secret exclusion and permanent original-key
 * replay. Not executed in coding phase.
 */
class DiningIdentityServiceTest {
    DiningIdentityService service;
    JdbcTemplate jdbc;
    /** 让代客会话建好之后的最后一次写（回填防重行）失败。 */
    boolean failReceipt;
    final MutableClock clock = new MutableClock();

    @BeforeEach
    void setup() throws Exception {
        var source =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:identity_"
                                + UUID.randomUUID()
                                + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        jdbc = new JdbcTemplate(source);
        ReceiptTable.create(jdbc);
        jdbc.execute("CREATE TABLE ind_store_device(id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "device_no VARCHAR(32) UNIQUE,device_type VARCHAR(16),display_name VARCHAR(64),"
                + "status VARCHAR(10),generation BIGINT,credential_hash VARBINARY(64),deleted INT,version BIGINT,"
                + "created_at TIMESTAMP,created_by VARCHAR(64),updated_at TIMESTAMP,updated_by VARCHAR(64))");
        jdbc.execute(
                "CREATE TABLE fnb_guest_session(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no"
                        + " VARCHAR(32),entity_no VARCHAR(32),created_at TIMESTAMP,created_by"
                        + " VARCHAR(32),updated_at TIMESTAMP,updated_by VARCHAR(32),version"
                        + " BIGINT,deleted INT,session_no VARCHAR(32) UNIQUE,check_no"
                        + " VARCHAR(32),buyer_no VARCHAR(32),device_no VARCHAR(32),token_hash"
                        + " VARBINARY(64),expires_at TIMESTAMP,scope VARCHAR(4000),store_no"
                        + " VARCHAR(32),table_no VARCHAR(32),revoked_at TIMESTAMP,party_kind"
                        + " VARCHAR(16),display_name VARCHAR(64),issued_by VARCHAR(64),"
                        + "device_generation BIGINT)");
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        var plugins = new MybatisPlusInterceptor();
        plugins.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        config.addInterceptor(plugins);
        for (var type :
                List.of(
                        DeviceMapper.class,
                        OperationReceiptMapper.class,
                        GuestSessionMapper.class)) {
            config.addMapper(type);
        }
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        var template = new SqlSessionTemplate(factory.getObject());
        var receipts = template.getMapper(OperationReceiptMapper.class);
        OperationReceiptMapper checkedReceipts = (OperationReceiptMapper) Proxy.newProxyInstance(
                OperationReceiptMapper.class.getClassLoader(), new Class<?>[] {OperationReceiptMapper.class},
                (proxy, method, args) -> {
                    if (failReceipt && "updateById".equals(method.getName())) {
                        throw new IllegalStateException("receipt write failed");
                    }
                    try {
                        return method.invoke(receipts, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
        service =
                new DiningIdentityServiceImpl(
                        template.getMapper(DeviceMapper.class),
                        checkedReceipts,
                        template.getMapper(GuestSessionMapper.class),
                        mock(CheckMapper.class),
                        new DataSourceTransactionManager(source),
                        JsonMapper.builder().build(),
                        clock);
    }

    DeviceCredentialVO register() {
        return service.registerDevice(
                "E", "S", "ADMIN", new RegisterDeviceReq("DEVICE", 0L, "kiosk"), "register");
    }

    @Test
    void onlyHashesPersistAndOriginalReplayNeverReissuesSecrets() {
        var device = register();
        var session =
                service.createDeviceSession(
                        "E",
                        "S",
                        "DEVICE",
                        device.rawCredential(),
                        new DeviceSessionReq(3600),
                        "session");
        assertThat(device.rawCredential()).startsWith("fd_");
        assertThat(session.accessToken()).startsWith("fs_");
        assertThat(
                        service.registerDevice(
                                        "E",
                                        "S",
                                        "ADMIN",
                                        new RegisterDeviceReq("DEVICE", 0L, "kiosk"),
                                        "register")
                                .rawCredential())
                .isNull();
        assertThat(
                        service.createDeviceSession(
                                        "E",
                                        "S",
                                        "DEVICE",
                                        device.rawCredential(),
                                        new DeviceSessionReq(3600),
                                        "session")
                                .accessToken())
                .isNull();
        for (String receipt :
                jdbc.queryForList("SELECT result_json FROM fnb_operation_receipt", String.class)) {
            assertThat(receipt).doesNotContain(device.rawCredential(), session.accessToken());
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT credential_hash FROM ind_store_device", byte[].class))
                .containsExactly(sha256(device.rawCredential()));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT token_hash FROM fnb_guest_session WHERE session_no=?",
                                byte[].class,
                                session.party().sessionNo()))
                .containsExactly(sha256(session.accessToken()));
        assertThat(device.toString()).doesNotContain(device.rawCredential());
        assertThat(session.toString()).doesNotContain(session.accessToken());
        service.validateDeviceSession(session.party().sessionNo());
        assertThat(session.party().scope()).containsExactly("CART_DEVICE");
        assertThat(session.party().buyerNo()).isNull();
        assertThat(session.party().checkNo()).isNull();
    }

    /** 第一次的回应丢了：同键重试换到新凭证，能建会话；没送到的那个作废；用过之后不再重发。 */
    @Test
    void retriedRegistrationReturnsAUsableCredential() {
        var lost = register();
        var retried = register();
        assertThat(retried.rawCredential()).startsWith("fd_").isNotEqualTo(lost.rawCredential());
        assertThat(retried.device()).isEqualTo(lost.device());
        assertThat(service.device("E", "S", "DEVICE")).isEqualTo(lost.device());
        assertThatThrownBy(() -> service.createDeviceSession(
                "E", "S", "DEVICE", lost.rawCredential(), new DeviceSessionReq(3600), "old"))
                .isInstanceOf(BizException.class);
        var session = service.createDeviceSession(
                "E", "S", "DEVICE", retried.rawCredential(), new DeviceSessionReq(3600), "new");
        service.validateDeviceSession(session.party().sessionNo());
        assertThat(register().rawCredential()).isNull();

        service.revokeDevice("E", "S", "ADMIN", "DEVICE", new VersionReq(0L, "lost"), "revoke");
        assertThatThrownBy(this::register).isInstanceOf(BizException.class);
    }

    @Test
    void revokeAndReregisterCannotReviveOldDeviceSession() {
        var device = register();
        var session =
                service.createDeviceSession(
                        "E",
                        "S",
                        "DEVICE",
                        device.rawCredential(),
                        new DeviceSessionReq(3600),
                        "session");
        var revoked =
                service.revokeDevice(
                        "E", "S", "ADMIN", "DEVICE", new VersionReq(0L, "lost"), "revoke");
        assertThat(revoked.status()).isEqualTo("REVOKED");
        assertThatThrownBy(() -> service.validateDeviceSession(session.party().sessionNo()))
                .isInstanceOf(BizException.class);
        service.registerDevice(
                "E",
                "S",
                "ADMIN",
                new RegisterDeviceReq("DEVICE", 1L, "replacement"),
                "reregister");
        assertThatThrownBy(() -> service.validateDeviceSession(session.party().sessionNo()))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(
                        () ->
                                service.createDeviceSession(
                                        "E",
                                        "S",
                                        "DEVICE",
                                        device.rawCredential(),
                                        new DeviceSessionReq(3600),
                                        "bad"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void staffPartyIsRealGuestSourceAndCrossStoreOrRevocationCannotAuthorizeIt() {
        var created =
                service.createStaffParty(
                        "E", "S", "STAFF", new StaffPartyReq(null, "walk in", 3600), "party");
        var party = service.party("E", "S", created.party().sessionNo());
        assertThat(party.kind()).isEqualTo("GUEST");
        assertThat(party.scope()).containsExactly("STAFF_PARTY");
        assertThat(party.buyerNo()).isNull();
        assertThat(party.deviceNo()).isNull();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fnb_guest_session WHERE session_no=?",
                                Integer.class,
                                party.sessionNo()))
                .isOne();
        assertThatThrownBy(() -> service.party("E", "OTHER", party.sessionNo()))
                .isInstanceOf(BizException.class);
        service.revokeParty(
                "E", "S", "STAFF", party.sessionNo(), new VersionReq(0L, "done"), "end");
        assertThatThrownBy(() -> service.party("E", "S", party.sessionNo()))
                .isInstanceOf(BizException.class);
    }

    @Test
    void expiryAndChangedOriginalRequestRemainRejected() {
        var created =
                service.createStaffParty(
                        "E", "S", "STAFF", new StaffPartyReq(null, "walk in", 60), "party");
        clock.seconds = 61;
        assertThatThrownBy(() -> service.party("E", "S", created.party().sessionNo()))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(
                        () ->
                                service.createStaffParty(
                                        "E",
                                        "S",
                                        "STAFF",
                                        new StaffPartyReq(null, "other", 60),
                                        "party"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void deviceNumberTakenByAnotherKindOfScreenCannotBecomeAnOrderScreen() {
        jdbc.update("INSERT INTO ind_store_device(tenant_no,entity_no,store_no,device_no,device_type,status,"
                + "generation,deleted,version) VALUES('MAIN','E','S','DEVICE','KDS','ACTIVE',0,0,0)");
        assertThatThrownBy(this::register).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.device("E", "S", "DEVICE")).isInstanceOf(BizException.class);
        assertThat(jdbc.queryForObject("SELECT device_type FROM ind_store_device", String.class)).isEqualTo("KDS");
    }

    @Test
    void sameDeviceOrRevocationKeyWithChangedPayloadCannotAdvanceGeneration() {
        register();
        assertThatThrownBy(
                        () ->
                                service.registerDevice(
                                        "E",
                                        "S",
                                        "ADMIN",
                                        new RegisterDeviceReq("DEVICE", 0L, "other"),
                                        "register"))
                .isInstanceOf(BizException.class);
        assertThat(service.device("E", "S", "DEVICE").generation()).isEqualTo(1);
        service.revokeDevice("E", "S", "ADMIN", "DEVICE", new VersionReq(0L, "lost"), "revoke");
        assertThatThrownBy(
                        () ->
                                service.revokeDevice(
                                        "E",
                                        "S",
                                        "ADMIN",
                                        "DEVICE",
                                        new VersionReq(0L, "different"),
                                        "revoke"))
                .isInstanceOf(BizException.class);
        assertThat(service.device("E", "S", "DEVICE").generation()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ind_store_device", Integer.class))
                .isOne();
    }

    @Test
    void receiptFailureRollsBackPartyAndItsCredentialHashAndOperationReceipt() {
        failReceipt = true;
        assertThatThrownBy(
                        () ->
                                service.createStaffParty(
                                        "E",
                                        "S",
                                        "STAFF",
                                        new StaffPartyReq(null, "walk in", 3600),
                                        "rollback"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fnb_guest_session", Integer.class))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class))
                .isZero();
    }

    private static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static class MutableClock extends Clock {
        long seconds;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.parse("2026-10-24T00:00:00Z").plusSeconds(seconds);
        }
    }
}
