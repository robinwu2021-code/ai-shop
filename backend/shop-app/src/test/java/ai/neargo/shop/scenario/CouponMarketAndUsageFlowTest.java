package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponUsageVO;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemCommand;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.CouponUsageService;
import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.promotion.service.CouponWalletService;
import ai.neargo.shop.spi.marketing.CouponPort.MerchantAmount;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 券的币种跟着商家所在市场；商户查得到每一笔核销。 */
@SpringBootTest
@ActiveProfiles("test")
class CouponMarketAndUsageFlowTest {

    @Autowired private CouponTemplateService templates;
    @Autowired private CouponGrantService grants;
    @Autowired private CouponUseService uses;
    @Autowired private CouponRedeemService redeems;
    @Autowired private CouponWalletService wallet;
    @Autowired private CouponUsageService usages;
    @Autowired private JdbcTemplate db;
    @Autowired private PlatformTransactionManager mainTx;

    private static int seq = 5200;
    private String entity;
    private String store;
    private String user;

    @BeforeEach
    void setUp() {
        entity = merchant();
        store = "ST-" + entity;
        user = "U-CMU-" + seq;
    }

    private String merchant() {
        String no = "M-CMU-" + (++seq);
        db.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,'ACTIVE','TW','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, no);
        db.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", "ST-" + no, no, no);
        return no;
    }

    private String cash(String owner) {
        return new CouponFixture(templates).cash(owner, "减十元" + seq, 1_000, 0, 10, 2);
    }

    private void use(String coupon, String order, String merchant) {
        var off = uses.quote(user, coupon, List.of(new MerchantAmount(merchant, 6_000)));
        new TransactionTemplate(mainTx).executeWithoutResult(tx -> uses.use(user, coupon, order, off));
    }

    private List<CouponUsageVO> list(String couponNo, String storeNo, Long from, Long to) {
        return usages.list(entity, couponNo, storeNo, from, to, 1, 20).records();
    }

    @Test
    @DisplayName("AC5 台湾商家建的券是台币，用券记录也是；改券之后不变")
    void couponFollowsMerchantMarket() {
        String no = cash(entity);
        assertThat(db.queryForObject("SELECT currency FROM ent_template WHERE template_no=?", String.class, no))
                .isEqualTo("TWD");
        assertThat(db.queryForObject("SELECT currency FROM pmt_quota WHERE target_no=? AND quota_dimension='TOTAL'",
                String.class, no)).isEqualTo("TWD");

        use(grants.claim(user, no, null), "O-CMU-" + seq, entity);
        assertThat(list(no, null, null, null)).singleElement().extracting(CouponUsageVO::currency).isEqualTo("TWD");
        assertThat(db.queryForObject("SELECT currency FROM ent_use_intent WHERE source_no=?", String.class,
                "O-CMU-" + seq)).isEqualTo("TWD");
    }

    @Test
    @DisplayName("AC5 2026-12-22 前发出的券快照里没有币种：照样能用，按商家市场记")
    void couponIssuedBeforeCurrencyWasRecordedStillWorks() {
        String held = grants.claim(user, cash(entity), null);
        String rule = db.queryForObject("SELECT rule_snapshot FROM ent_instance WHERE instance_no=?",
                String.class, held);
        assertThat(rule).contains("\"currency\":\"TWD\"");
        db.update("UPDATE ent_instance SET rule_snapshot=? WHERE instance_no=?",
                rule.replace(",\"currency\":\"TWD\"", ""), held);

        use(held, "O-CMU-" + seq, entity);
        assertThat(list(null, null, null, null)).singleElement().extracting(CouponUsageVO::currency).isEqualTo("TWD");
    }

    @Test
    @DisplayName("AC11 线上用的、到店核的都在记录里；取消的那笔带退回时刻；按券、门店、时间筛；别家看不到")
    void merchantSeesEveryRedemption() {
        long start = System.currentTimeMillis();
        String online = cash(entity);
        String order = "O-CMU-" + seq;
        use(grants.claim(user, online, null), order, entity);
        uses.giveBack(order);

        String inStore = templates.save(entity, new CouponSaveCmd(null, "到店领鸡蛋", PmtCoupon.CASH, 300L, null, null,
                0L, null, PmtCoupon.SCOPE_ALL, List.of(), null, PmtCoupon.RELATIVE, null, null, 30,
                PmtCoupon.ISSUE_ACTIVITY, PmtCoupon.REDEEM_STORE_CODE, 1, 50, 1, null), "OP").couponNo();
        grants.reward(user, inStore, 1, "ACT-" + seq, "K1");
        var held = wallet.all(user).stream().filter(c -> c.couponNo().equals(inStore)).findFirst().orElseThrow();
        redeems.redeem(new RedeemCommand(entity, store, "STAFF-1", held.redeemCode(), 1, null, null));

        assertThat(list(null, null, start, System.currentTimeMillis() + 1)).hasSize(2);
        assertThat(list(online, null, null, null)).singleElement().satisfies(u -> {
            assertThat(u.couponNo()).isEqualTo(online);
            assertThat(u.orderNo()).isEqualTo(order);
            assertThat(u.amountMinor()).isEqualTo(1_000);
            assertThat(u.storeNo()).isNull();
            assertThat(u.revertedAt()).as("单取消了，券退回去了").isNotNull();
        });
        assertThat(list(null, store, null, null)).singleElement().satisfies(u -> {
            assertThat(u.couponNo()).isEqualTo(inStore);
            assertThat(u.userCouponNo()).isEqualTo(held.userCouponNo());
            assertThat(u.documentNo()).isNotBlank();
            assertThat(u.operatorNo()).isEqualTo("STAFF-1");
            assertThat(u.orderNo()).isNull();
            assertThat(u.revertedAt()).isNull();
        });
        assertThat(list(null, null, null, start)).as("开始之前没有").isEmpty();
        assertThat(usages.list(entity, null, null, null, null, 2, 1).total()).isEqualTo(2);
        assertThat(usages.list(merchant(), null, null, null, null, 1, 20).records()).isEmpty();
    }
}
