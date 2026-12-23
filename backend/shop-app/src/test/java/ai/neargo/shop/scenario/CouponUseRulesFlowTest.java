package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.CouponWalletService;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.CouponPort.MerchantAmount;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 券能不能用、减多少、用了几次、怎么退；建券时哪些写法不许过。 */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:coupon-use-rules;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class CouponUseRulesFlowTest {

    private static final long DAY = 86_400_000L;

    @Autowired private CouponPort port;
    @Autowired private CouponTemplateService coupons;
    @Autowired private CouponGrantService grants;
    @Autowired private CouponWalletService wallet;
    @Autowired private JdbcTemplate db;

    private final String entity = "M-CUR-" + id();
    private final String user = "U-CUR-" + id();
    private final String store = "S-CUR-" + id();

    @BeforeEach
    void merchant() {
        StoreOwnerFixture.store(db, entity, store);
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 12);
    }

    /** 满 50 减 10，全店，昨天开始；要改哪一项就换哪一项 */
    private CouponSaveCmd cash(String scope, List<String> refs, long startAt, int times, int perUser) {
        return new CouponSaveCmd(null, "减十元", PmtCoupon.CASH, 1_000L, null, null, 5_000L, null, scope, refs, null,
                PmtCoupon.ABSOLUTE, startAt, startAt + 30 * DAY, null, PmtCoupon.ISSUE_CENTER, PmtCoupon.REDEEM_ORDER,
                times, 10, perUser, null);
    }

    private String held(CouponSaveCmd cmd) {
        return grants.claim(user, coupons.save(entity, cmd, "OP").couponNo(), id());
    }

    private static long yesterday() {
        return System.currentTimeMillis() - DAY;
    }

    private static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("门槛只算本店的商品额；减的钱按本店各门店的商品额分，别家不分")
    void thresholdAndSharesCountOnlyTheMerchantsOwnGoods() {
        String no = held(cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 1, 1));
        refused(ErrorCode.COUPON_NOT_APPLICABLE, () -> port.allocate(user, no,
                List.of(new MerchantAmount(entity, 4_999, "S1"), new MerchantAmount("OTHER", 90_000, "S9"))));

        var a = port.allocate(user, no, List.of(new MerchantAmount(entity, 6_000, "S1"),
                new MerchantAmount(entity, 2_000, "S2"), new MerchantAmount("OTHER", 90_000, "S9")));
        assertThat(a.totalDiscount()).isEqualTo(1_000);
        assertThat(a.byMerchant()).isTrue();
        assertThat(a.discountOf(entity, "S1")).isEqualTo(750);
        assertThat(a.discountOf(entity, "S2")).isEqualTo(250);
        assertThat(a.discountOf("OTHER")).isZero();
    }

    @Test
    @DisplayName("指定门店的券只减那家店出的货，别家店出的货不算门槛也不减")
    void storeScopedCouponOnlyAppliesAtItsStores() {
        String no = held(cash(PmtCoupon.SCOPE_STORE, List.of(store), yesterday(), 1, 1));
        refused(ErrorCode.COUPON_NOT_APPLICABLE,
                () -> port.allocate(user, no, List.of(new MerchantAmount(entity, 6_000, "ELSEWHERE"))));
        var a = port.allocate(user, no,
                List.of(new MerchantAmount(entity, 6_000, store), new MerchantAmount(entity, 4_000, "ELSEWHERE")));
        assertThat(a.shares()).singleElement().satisfies(s -> {
            assertThat(s.storeNo()).isEqualTo(store);
            assertThat(s.amount()).isEqualTo(1_000);
        });
    }

    @Test
    @DisplayName("还没到开始时间的券，拿到手也不能用，也不算可用券")
    void couponIsNotUsableBeforeItStarts() {
        String no = coupons.save(entity, cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 1, 1), "OP").couponNo();
        String mine = grants.claim(user, no, id());
        assertThat(port.heldUsable(user)).containsExactly(mine);
        db.update("UPDATE ent_instance SET effective_from=? WHERE instance_no=?",
                LocalDateTime.now().plusDays(1), mine);
        assertThat(port.heldUsable(user)).isEmpty();
        assertThat(wallet.held(user)).singleElement().satisfies(h -> assertThat(h.usableNow()).isFalse());
        refused(ErrorCode.COUPON_NOT_APPLICABLE,
                () -> port.allocate(user, mine, List.of(new MerchantAmount(entity, 6_000, "S1"))));
    }

    @Test
    @DisplayName("能用三次的券：两单各用一次，取消哪一单就退哪一次，重复取消不多退")
    void eachOrderGivesBackItsOwnUse() {
        String no = held(cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 3, 1));
        var goods = List.of(new MerchantAmount(entity, 6_000, "S1"));
        String a = "OA-" + id();
        String b = "OB-" + id();
        port.markUsed(user, no, a, port.allocate(user, no, goods));
        port.markUsed(user, no, b, port.allocate(user, no, goods));
        assertThat(remaining(no)).isEqualTo(1);
        port.release(a);
        port.release(a);
        assertThat(remaining(no)).isEqualTo(2);
        assertThat(port.usedTitleOf(a)).isNull();
        assertThat(port.usedOf(b)).isEqualTo(new CouponPort.UsedCoupon("减十元", PmtCoupon.BY_MERCHANT));
        port.release(b);
        assertThat(remaining(no)).isEqualTo(3);
    }

    @Test
    @DisplayName("同一张券两个人（两台设备）同时下单：只有一单用得上")
    void oneCouponIsUsedOnce() throws Exception {
        String no = held(cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 1, 1));
        var allocation = port.allocate(user, no, List.of(new MerchantAmount(entity, 6_000, "S1")));
        List<Object> results = together(2, i -> {
            port.markUsed(user, no, "OR" + i + "-" + id(), allocation);
            return "ok";
        });
        assertThat(results).filteredOn("ok"::equals).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof BizException).singleElement()
                .satisfies(e -> assertThat(((BizException) e).errorCode()).isEqualTo(ErrorCode.COUPON_NOT_APPLICABLE));
        assertThat(remaining(no)).isZero();
    }

    @Test
    @DisplayName("每人限领 1 张：同一个人同时点 6 次，只到手 1 张")
    void simultaneousClaimsRespectThePerUserLimit() throws Exception {
        String no = coupons.save(entity, cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 1, 1), "OP").couponNo();
        List<Object> results = together(6, i -> grants.claim(user, no, "K" + i + id()));
        assertThat(results).filteredOn(r -> r instanceof String).hasSize(1);
        assertThat(wallet.held(user)).hasSize(1);
    }

    @Test
    @DisplayName("八位顾客同时第一次领同一张券：每人都领到，没有人报错")
    void differentCustomersClaimAtTheSameTime() throws Exception {
        String no = coupons.save(entity, cash(PmtCoupon.SCOPE_ALL, List.of(), yesterday(), 1, 1), "OP").couponNo();
        List<Object> results = together(8, i -> grants.claim(user + i, no, "K" + id()));
        assertThat(results).hasSize(8).allMatch(r -> r instanceof String).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("建券：折扣写成百分数、折扣不封顶、预算兜不住、下单券按类目限定，都不许过")
    void riskyCouponsAreRefusedWhenSaved() {
        refused(ErrorCode.COUPON_RATE_INVALID, () -> save(PmtCoupon.PERCENT, 88, 1_000L, PmtCoupon.SCOPE_ALL, null));
        refused(ErrorCode.COUPON_DISCOUNT_CAP_REQUIRED,
                () -> save(PmtCoupon.PERCENT, 8_800, null, PmtCoupon.SCOPE_ALL, null));
        refused(ErrorCode.COUPON_BUDGET_BELOW_EXPOSURE,
                () -> save(PmtCoupon.CASH, 1_000, null, PmtCoupon.SCOPE_ALL, 9_999L));
        refused(ErrorCode.COUPON_SCOPE_UNSUPPORTED,
                () -> save(PmtCoupon.CASH, 1_000, null, PmtCoupon.SCOPE_CATEGORY, null));
        assertThat(coupons.list(entity, true)).isEmpty();
        save(PmtCoupon.CASH, 1_000, null, PmtCoupon.SCOPE_ALL, 10_000L);
        assertThat(coupons.list(entity, true)).hasSize(1);
    }

    private void save(String mode, long value, Long cap, String scope, Long budget) {
        List<String> refs = PmtCoupon.SCOPE_ALL.equals(scope) ? List.of() : List.of("C1");
        coupons.save(entity, new CouponSaveCmd(null, "试建", mode, value, cap, null, 0L, null, scope, refs, null,
                PmtCoupon.RELATIVE, null, null, 7, PmtCoupon.ISSUE_CENTER, PmtCoupon.REDEEM_ORDER, 1, 10, 1, budget), "OP");
    }

    private int remaining(String no) {
        return db.queryForObject("SELECT remaining_units FROM ent_instance WHERE instance_no=?", Integer.class, no);
    }

    private interface Attempt {
        Object run(int index) throws Exception;
    }

    /** 同时起跑；结果是返回值或业务异常 */
    private static List<Object> together(int threads, Attempt attempt) throws Exception {
        var start = new CountDownLatch(1);
        List<Object> out = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Object>> running = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                Callable<Object> one = () -> {
                    start.await();
                    try {
                        return attempt.run(index);
                    } catch (BizException e) {
                        return e;
                    }
                };
                running.add(pool.submit(one));
            }
            start.countDown();
            for (Future<Object> f : running) {
                out.add(f.get());
            }
        }
        return out;
    }
}
