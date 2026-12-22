package ai.neargo.shop.scenario;


import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStore.SessionData;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.member.dto.MemberCodeScope;
import ai.neargo.shop.member.service.MemberCodeResolveService;
import ai.neargo.shop.product.service.StoreSalesCatalogService;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.support.FakeNearPay;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import javax.sql.DataSource;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${CHECKOUT_NATIVE_MYSQL_URL:jdbc:h2:mem:checkout-pricing;"
                    + "MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "shop.member-code.enabled=true",
            "shop.member.guest.credential-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        })
@ActiveProfiles("test")
abstract class CheckoutFlowFixture {
    @Autowired protected TokenStores tokens;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected StoreSalesCatalogService catalogs;
    @Autowired protected MemberCodeResolveService identities;
    @Autowired protected DataSource dataSource;
    @Autowired protected FakeNearPay nearPay;
    protected String entity;
    protected String store;
    protected String actor;
    protected String buyer;
    protected String sku;
    protected String goods;
    protected String reference;

    @BeforeEach
    void fixture() {
        String id = UUID.randomUUID().toString().substring(0, 8);
        entity = "QE-" + id;
        store = "QS-" + id;
        actor = "QA-" + id;
        buyer = "QU-" + id;
        goods = "QG-" + id;
        sku = "QK-" + id;
        jdbc.update(
                "INSERT INTO mch_entity(entity_no,name,status,created_at,updated_at) "
                        + "VALUES (?,'quote owner','ACTIVE',NOW(),NOW())",
                entity);
        jdbc.update(
                "INSERT INTO mch_store(entity_no,store_no,name,status,created_at,updated_at) "
                        + "VALUES (?,?,'quote store','ACTIVE',NOW(),NOW())",
                entity,
                store);
        jdbc.update(
                "INSERT INTO"
                        + " mch_account(entity_no,mch_account_no,user_no,is_owner,status,created_at,updated_at)"
                        + " VALUES (?,?,?,1,'ACTIVE',NOW(),NOW())",
                entity,
                actor,
                actor + "-user");
        jdbc.update(
                "INSERT INTO usr_account(user_no,nickname,status,created_at,updated_at) "
                        + "VALUES (?,'quote buyer','NORMAL',NOW(),NOW())",
                buyer);
        jdbc.update(
                "INSERT INTO"
                        + " prd_goods(goods_no,entity_no,store_no,title,type,on_sale,audit_status,"
                          + "fulfillments,duration_min,created_at,updated_at)"
                        + " VALUES (?,?,?,'Ordinary"
                        + " service','SERVICE',1,'APPROVED','[\"STORE_VERIFY\"]',30,NOW(),NOW())",
                goods,
                entity,
                store);
        jdbc.update(
                "INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,price,"
                        + "created_at,updated_at) VALUES (?,?,?,'CN',101,NOW(),NOW())",
                sku,
                goods,
                entity);
        SkuBalanceFixture.seed(jdbc, sku, 100, 0);
        asMerchant(
                () ->
                        catalogs.publish(
                                entity,
                                store,
                                actor,
                                new StoreSalesCatalogPort.PublishReq(
                                        0L,
                                        OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                                        "UTC",
                                        List.of(),
                                        List.of(
                                                new StoreSalesCatalogPort.Entry(
                                                        sku,
                                                        null,
                                                        0,
                                                        true,
                                                        StoreSalesCatalogPort.SalesMode
                                                                .UNRESTRICTED,
                                                        List.of()))),
                                "catalog-" + id));
        String code = identities.issue("MAIN", buyer).memberCode();
        reference =
                asMerchant(
                                () ->
                                        identities.resolve(
                                                new MemberCodeScope("MAIN", entity, store, actor),
                                                code))
                        .customerRef();
    }

    protected <T> T asBuyer(Supplier<T> action) {
        var user = LoginUser.consumer(buyer, "checkout buyer");
        var pool = tokens.of(Realm.CONSUMER);
        String token = pool.issue(new SessionData(user));
        var context = SecurityContextHolder.createEmptyContext();
        var auth = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
        auth.setDetails(token);
        context.setAuthentication(auth);
        var original = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(original);
            pool.revoke(token);
        }
    }

    protected <T> T asMerchant(Supplier<T> work) {
        return DelegatedIdentityContext.call(
                new DelegatedIdentity("MAIN", "MERCHANT", "MCH", actor), work);
    }

    protected long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }
}
