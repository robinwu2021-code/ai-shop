package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.dto.MemberCodeScope;
import ai.neargo.shop.member.service.MemberCodeResolveService;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.ClassUtils;

/**
 * 宿主装上美业插件后，用真实的会员码票据登记并认领散客（真 MySQL）。
 * 反射调用插件：默认的零售构建不依赖美业模块。
 *
 * <p>主库由 {@code SHOP_TEST_DB=mysql} 建，行业库在这里按设计脚本另建：
 * {@code SHOP_TEST_DB=mysql mvn -pl shop-app -am test -Pbeauty-embedded -Dtest=BeautyReceptionIdentityIT
 * -Dbeauty.reception.test.native=true -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(properties = {"shop.member-code.enabled=true", "shop.beauty.enabled=true",
        "shop.beauty.deployment=embedded",
        "shop.member.guest.credential-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "beauty.reception.test.native", matches = "true")
class BeautyReceptionIdentityIT {
    private static final String INDUSTRY = "shopt_ind_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
    private static DriverManagerDataSource mysql(String database) {
        return new DriverManagerDataSource(env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:"
                + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/" + database
                + "?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=UTC",
                env("SHOP_TEST_MYSQL_USER", "root"), env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
    }
    @DynamicPropertySource static void industryDatabase(DynamicPropertyRegistry registry) {
        new JdbcTemplate(mysql("")).execute("CREATE DATABASE " + INDUSTRY + " CHARACTER SET utf8mb4");
        var source = mysql(INDUSTRY);
        new ResourceDatabasePopulator(new FileSystemResource("../../backend-plugins/shop-industry-beauty/"
                + "beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql")).execute(source);
        registry.add("shop.datasources.n_industry.url", source::getUrl);
        registry.add("shop.datasources.n_industry.username", source::getUsername);
        registry.add("shop.datasources.n_industry.password", source::getPassword);
        registry.add("shop.modules.industry.datasource", () -> "n_industry");
    }
    @AfterAll static void dropIndustryDatabase() {
        new JdbcTemplate(mysql("")).execute("DROP DATABASE IF EXISTS " + INDUSTRY);
    }

    private final JdbcTemplate industry = new JdbcTemplate(mysql(INDUSTRY));
    @Autowired JdbcTemplate sql;
    @Autowired ApplicationContext context;
    @Autowired MemberCodeResolveService codes;
    @Autowired CustomerIdentityPort identities;
    private String entity, store, actor, manager, user;
    private Object service;
    @BeforeEach void fixture() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        entity = "RE-" + suffix; store = "RS-" + suffix; actor = "RA-" + suffix;
        manager = "RM-" + suffix; user = "RU-" + suffix;
        sql.update("INSERT INTO mch_entity(entity_no,name,status,created_at,updated_at) "
                + "VALUES (?,'reception','ACTIVE',NOW(),NOW())", entity);
        sql.update("INSERT INTO mch_store(entity_no,store_no,name,status,created_at,updated_at) "
                + "VALUES (?,?,'reception','ACTIVE',NOW(),NOW())", entity, store);
        for (String account : List.of(actor, manager)) {
            sql.update("INSERT INTO mch_account(entity_no,mch_account_no,user_no,is_owner,status,created_at,updated_at) "
                    + "VALUES (?,?,?,1,'ACTIVE',NOW(),NOW())", entity, account, account);
        }
        sql.update("INSERT INTO usr_account(user_no,nickname,status,created_at,updated_at) "
                + "VALUES (?,'reception customer','NORMAL',NOW(),NOW())", user);
        service = context.getBean(type("service.GuestRegistrationService"));
    }
    /** 登记与认领都写行业库；票据过期后同一请求仍返回原结果，停用的员工不行。 */
    @Test void realTicketClaimsTheGuestAndCommittedResultOutlivesTheTicket() {
        Object registration = as(actor, () -> register("private-contact", "registration"));
        assertThat(as(actor, () -> register("private-contact", "registration"))).isEqualTo(registration);
        rejected(() -> as(actor, () -> register("changed-contact", "registration")), ErrorCode.CONFLICT);
        assertThat(count("ind_guest_registration")).isOne();
        String guest = (String) value(registration, "guestNo");
        String token = (String) value(registration, "claimToken");
        String ref = reference(actor);
        Object claimed = as(actor, () -> claim(actor, guest, ref, token, "claim"));
        assertThat(value(claimed, "userNo")).isEqualTo(user);
        assertThat(industry.queryForObject("SELECT claimed_user_no FROM ind_guest_registration WHERE guest_no=?",
                String.class, guest)).isEqualTo(user);
        assertThat(count("bty_guest_claim_receipt")).isOne();
        assertThat(industry.queryForObject("SELECT frozen_payload FROM bty_reception_operation WHERE entity_no=?"
                + " AND action='CLAIM_GUEST'", String.class, entity)).contains(user, guest)
                .doesNotContain(ref, token, "contact");
        sql.update("UPDATE auth_ticket SET expires_at=DATE_SUB(NOW(),INTERVAL 1 SECOND), "
                + "issued_at=DATE_SUB(NOW(),INTERVAL 3 MINUTE) WHERE user_no=?", user);
        assertThat(as(actor, () -> claim(actor, guest, ref, token, "claim"))).isEqualTo(claimed);
        sql.update("UPDATE mch_account SET status='SUSPENDED' WHERE mch_account_no=?", actor);
        rejected(() -> as(actor, () -> claim(actor, guest, ref, token, "claim")), ErrorCode.FORBIDDEN);
    }
    @Test void referenceIssuedToAnotherEmployeeCannotClaim() {
        Object registration = as(actor, () -> register("contact", "registration"));
        String guest = (String) value(registration, "guestNo"), token = (String) value(registration, "claimToken");
        String wrongActorRef = reference(actor);
        rejected(() -> as(manager, () -> claim(manager, guest, wrongActorRef, token, "claim")), ErrorCode.NOT_FOUND);
        String current = reference(manager);
        assertThat(value(as(manager, () -> claim(manager, guest, current, token, "claim")), "userNo")).isEqualTo(user);
    }
    @Test void strictOwnerCapabilityChecksCurrentCustomerGrantAndContextBeforeTicket() {
        String ref = reference(actor);
        var c = new EntitlementContext("MAIN", actor, "strict", "b".repeat(64));
        var query = new CustomerIdentityPort.ReferenceQuery(entity, store, ref);
        assertThat(as(actor, () -> identities.resolveClaimReference(c, query)).userNo()).isEqualTo(user);
        rejected(() -> as(manager, () -> identities.resolveClaimReference(c, query)), ErrorCode.FORBIDDEN);
        rejected(() -> as(actor, () -> identities.resolveClaimReference(c,
                new CustomerIdentityPort.ReferenceQuery(entity, "FOREIGN", ref))), ErrorCode.FORBIDDEN);
        sql.update("UPDATE mch_account SET status='SUSPENDED' WHERE mch_account_no=?", actor);
        rejected(() -> as(actor, () -> identities.resolveClaimReference(c, query)), ErrorCode.FORBIDDEN);
    }
    private String reference(String account) {
        String mc1 = codes.issue("MAIN", user).memberCode(); assertThat(mc1).startsWith("mc1_");
        String cr1 = as(account, () -> codes.resolve(new MemberCodeScope("MAIN", entity, store, account), mc1)
                .customerRef()); assertThat(cr1).startsWith("cr1_"); return cr1;
    }
    private Object register(String contact, String key) {
        return call(service, "registerGuest", entity, store, DelegatedIdentityContext.current().actorNo(),
                dto("RegisterGuestReq", contact, "Guest", true), key);
    }
    private Object claim(String account, String guest, String ref, String token, String key) {
        return call(service, "claimGuest", entity, store, account, guest, dto("ClaimGuestReq", ref, token), key);
    }
    private long count(String table) {
        return industry.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE entity_no=?", Long.class, entity);
    }
    private <T> T as(String account, Supplier<T> action) {
        return DelegatedIdentityContext.call(new DelegatedIdentity("MAIN", "MERCHANT", "MCH", account), action);
    }
    private Class<?> type(String name) {
        return ClassUtils.resolveClassName("ai.neargo.shop.beauty." + name, getClass().getClassLoader());
    }
    private Object dto(String name, Object... args) {
        try { return Arrays.stream(type("dto." + name).getConstructors())
                .filter(constructor -> constructor
                        .getParameterCount() == args.length).findFirst().orElseThrow().newInstance(args); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private Object value(Object object, String field) { return call(object, field); }
    private Object call(Object target, String method, Object... args) {
        try {
            return Arrays.stream(target.getClass().getMethods()).filter(m -> m.getName().equals(method)
                    && m.getParameterCount() == args.length).findFirst().orElseThrow().invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new AssertionError(e.getCause());
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private void rejected(Runnable action, ErrorCode error) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(error));
    }
}
