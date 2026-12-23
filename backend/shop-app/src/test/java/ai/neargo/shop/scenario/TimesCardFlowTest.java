package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardVO;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemCommand;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemResult;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.promotion.service.TimesCardTemplateService;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.CardLine;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.OrderFact;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 次卡从定义、占名额、售卖到扣次、退款（TDD-次卡定义售卖扣次退次）。订单现状与商品用替身，卡落真库。 */
@SpringBootTest
@ActiveProfiles("test")
class TimesCardFlowTest {

    private static final int UNITS = 5;
    private static int seq;

    @Autowired private TimesCardTemplateService cards;
    @Autowired private TimesCardSaleService sales;
    @Autowired private CouponRedeemService redeems;
    @Autowired private JdbcTemplate main;
    @Autowired @Qualifier("transactionManager") private PlatformTransactionManager mainTx;
    @MockitoBean private TimesCardOrderPort orders;
    @MockitoSpyBean private GoodsQueryPort goods;
    private JdbcTemplate member;
    private String entity;
    private String store;
    private String otherStore;
    private String sku;
    private String user;
    private String order;

    @Autowired
    void memberData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        member = new JdbcTemplate(data);
    }

    @BeforeEach
    void merchant() {
        int n = ++seq;
        entity = "M-TC-" + n;
        store = "ST-TC-" + n;
        otherStore = "ST-TC2-" + n;
        sku = "SKU-TC-" + n;
        user = "U-TC-" + n;
        order = "SO-TC-" + n;
        main.update("INSERT INTO mch_entity(entity_no,name,status,tenant_no,created_at,updated_at)"
                + " VALUES (?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity, entity);
        for (String s : List.of(store, otherStore)) {
            main.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at)"
                    + " VALUES (?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", s, entity, s);
        }
        skuOfType("CARD");
    }

    // ---------------------------------------------------------------- 定义

    @Test
    @DisplayName("★★ 定义次卡：售价取规格价；同一个规格不能再卖第二种卡；商品类型不是次卡的拒绝")
    void oneSkuSellsOneCard() {
        TimesCardVO card = define(List.of(), List.of());
        assertThat(card.priceAmount()).isEqualTo(50_000L);
        assertThat(card.units()).isEqualTo(UNITS);
        assertThat(card.status()).isEqualTo("ACTIVE");
        refused(() -> define(List.of(), List.of()), ErrorCode.TIMES_CARD_SKU_TAKEN);

        skuOfType("PHYSICAL");
        refused(() -> define(List.of(), List.of()), ErrorCode.TIMES_CARD_SKU_INVALID);
    }

    @Test
    @DisplayName("★★ 停售、已结束的卖不了；没选会员的卖不了；没绑次卡的规格照常卖")
    void sellableOnlyWhenOnSaleAndBuyerKnown() {
        sales.requireSellable(entity, List.of(sku), false);

        TimesCardVO card = define(List.of(), List.of());
        sales.requireSellable(entity, List.of(sku), true);
        refused(() -> sales.requireSellable(entity, List.of(sku), false), ErrorCode.TIMES_CARD_BUYER_REQUIRED);

        cards.setStatus(entity, card.cardNo(), "PAUSED");
        refused(() -> sales.requireSellable(entity, List.of(sku), true), ErrorCode.TIMES_CARD_NOT_ON_SALE);
        cards.setStatus(entity, card.cardNo(), "ENDED");
        refused(() -> sales.requireSellable(entity, List.of(sku), true), ErrorCode.TIMES_CARD_NOT_ON_SALE);
        refused(() -> cards.setStatus(entity, card.cardNo(), "ACTIVE"), ErrorCode.BAD_REQUEST);
    }

    // ---------------------------------------------------------------- 发卡与收卡

    @Test
    @DisplayName("★★★ 付清事件来两次只发一次卡；没付清不发")
    void paidTwiceIssuesOnce() {
        TimesCardVO card = define(List.of(), List.of());
        facts(2, 0, false, 0L);
        sales.sync(order);
        assertThat(held()).isEmpty();

        paid(2);
        paid(2);
        assertThat(held()).hasSize(2).allSatisfy(c -> assertThat(c.remainingUnits()).isEqualTo(UNITS));
        assertThat(cards.get(entity, card.cardNo()).soldCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("★★★ 整单退：没用过的收回，重复的退款事件不多收；发过的名额不退")
    void fullRefundRevokesUnusedCards() {
        TimesCardVO card = define(List.of(), List.of());
        paid(2);
        sales.requireRefundable(order, Map.of());

        facts(2, 0, true, paidAt());
        sales.sync(order);
        sales.sync(order);
        assertThat(held()).isEmpty();
        assertThat(cards.get(entity, card.cardNo()).soldCount()).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ent_instance WHERE entity_no=? AND status='REVOKED'", entity))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 退款事件先到、付清事件后到：一张也不发")
    void refundedBeforeIssueGivesNothing() {
        define(List.of(), List.of());
        facts(1, 0, true, paidAt());
        sales.sync(order);
        sales.sync(order);
        assertThat(held()).isEmpty();
    }

    @Test
    @DisplayName("★★★ 用过的卡不能直接退：整单退拒绝，按件退只能退没用过的")
    void usedCardBlocksRefund() {
        define(List.of(), List.of());
        paid(2);
        use(held().getFirst().cardNo(), "K1");

        refused(() -> sales.requireRefundable(order, Map.of()), ErrorCode.TIMES_CARD_USED);
        refused(() -> sales.requireRefundable(order, Map.of("1", 2)), ErrorCode.TIMES_CARD_USED);
        sales.requireRefundable(order, Map.of("1", 1));
        sales.requireRefundable(order, Map.of("9", 3));
    }

    // ---------------------------------------------------------------- 扣次与退回

    @Test
    @DisplayName("★★★ 同一请求只扣一次；换个请求再扣一次")
    void sameRequestUsesOnce() {
        String card = sold();
        assertThat(use(card, "K1").duplicated()).isFalse();
        RedeemResult again = use(card, "K1");
        assertThat(again.duplicated()).isTrue();
        assertThat(again.remaining()).isEqualTo(UNITS - 1);
        assertThat(use(card, "K2").remaining()).isEqualTo(UNITS - 2);
    }

    @Test
    @DisplayName("★★★ 十个不同的请求同时扣一张 5 次的卡：正好成功 5 个，不超扣")
    void concurrentUsesNeverOverdraw() throws Exception {
        String card = sold();
        List<Callable<Boolean>> tries = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String key = "C" + i;
            tries.add(() -> {
                try {
                    use(card, key);
                    return true;
                } catch (BizException spent) {
                    return false;
                }
            });
        }
        int done = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (Future<Boolean> f : pool.invokeAll(tries)) {
                done += f.get() ? 1 : 0;
            }
        }
        assertThat(done).isEqualTo(UNITS);
        assertThat(count("SELECT remaining_units FROM ent_instance WHERE instance_no=?", card)).isZero();
        assertThat(count("SELECT COUNT(*) FROM ent_usage WHERE instance_no=?", card)).isEqualTo(UNITS);
    }

    @Test
    @DisplayName("★★★ 限定门店的卡：别家店扣不了")
    void storeLimitedCardStaysInItsStore() {
        define(List.of(store), List.of());
        paid(1);
        String card = held().getFirst().cardNo();
        refused(() -> consume(otherStore, card, null, "K1"), ErrorCode.COUPON_STORE_MISMATCH);
        assertThat(use(card, "K2").remaining()).isEqualTo(UNITS - 1);
    }

    @Test
    @DisplayName("★★ 限定商品的卡：用在别的商品上拒绝")
    void goodsLimitedCard() {
        define(List.of(), List.of("G-A", "G-B"));
        paid(1);
        String card = held().getFirst().cardNo();
        refused(() -> consume(card, "G-C", "K1"), ErrorCode.TIMES_CARD_GOODS_MISMATCH);
        refused(() -> consume(card, null, "K2"), ErrorCode.TIMES_CARD_GOODS_MISMATCH);
        assertThat(consume(card, "G-A", "K3").remaining()).isEqualTo(UNITS - 1);
    }

    @Test
    @DisplayName("★★ 改定义只影响之后卖出的卡")
    void editingKeepsSoldCards() {
        TimesCardVO card = define(List.of(), List.of());
        paid(1);
        cards.update(entity, card.cardNo(), save(10, List.of(), List.of()), "OP");
        assertThat(cards.get(entity, card.cardNo()).units()).isEqualTo(10);
        assertThat(held().getFirst().totalUnits()).isEqualTo(UNITS);
    }

    // ---------------------------------------------------------------- 总量上限与每人限购

    @Test
    @DisplayName("★★★ 下单就占名额：占满后别人下不了单，付清后占用转已售")
    void unpaidOrderHoldsTheLastCard() {
        String card = limited(2, null).cardNo();
        ordered(order, user, 2);
        refused(() -> ordered("B-" + order, "B-" + user, 1), ErrorCode.TIMES_CARD_SOLD_OUT);
        assertThat(cards.get(entity, card).heldCount()).isEqualTo(2);

        paid(2);
        paid(2);
        assertThat(held()).hasSize(2);
        assertThat(cards.get(entity, card).heldCount()).isZero();
        assertThat(cards.get(entity, card).soldCount()).isEqualTo(2);
        refused(() -> ordered("B-" + order, "B-" + user, 1), ErrorCode.TIMES_CARD_SOLD_OUT);
    }

    @Test
    @DisplayName("★★★ 没付款就取消：名额放开一次，别人又能买；已付清的整单退不放开")
    void cancelReleasesButRefundDoesNot() {
        String card = limited(1, null).cardNo();
        ordered(order, user, 1);
        facts(1, 0, true, 0L);
        sales.sync(order);
        sales.sync(order);
        assertThat(cards.get(entity, card).heldCount()).isZero();
        assertThat(held()).isEmpty();

        order = "B-" + order;
        ordered(order, user, 1);
        paid(1);
        facts(1, 0, true, paidAt());
        sales.sync(order);
        assertThat(held()).isEmpty();
        refused(() -> ordered("C-" + order, user, 1), ErrorCode.TIMES_CARD_SOLD_OUT);
    }

    @Test
    @DisplayName("★★★ 每人限购：没付款的也算；别人不受影响")
    void perUserLimitCountsUnpaid() {
        limited(null, 2);
        ordered(order, user, 1);
        refused(() -> ordered("B-" + order, user, 2), ErrorCode.TIMES_CARD_USER_LIMIT);
        ordered("B-" + order, user, 1);
        refused(() -> ordered("C-" + order, user, 1), ErrorCode.TIMES_CARD_USER_LIMIT);
        ordered("D-" + order, "B-" + user, 2);
    }

    @Test
    @DisplayName("★★★ 十个人同时抢最后三张：正好成功三个")
    void concurrentOrdersNeverOversell() throws Exception {
        String card = limited(3, 1).cardNo();
        List<Callable<Boolean>> tries = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String no = "P" + i + "-" + order;
            stub(no, "P" + i + "-" + user, 1, 0, false, 0L);
            tries.add(() -> {
                try {
                    sales.hold(no);
                    return true;
                } catch (BizException soldOut) {
                    return false;
                }
            });
        }
        int done = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (Future<Boolean> f : pool.invokeAll(tries)) {
                done += f.get() ? 1 : 0;
            }
        }
        assertThat(done).isEqualTo(3);
        assertThat(cards.get(entity, card).heldCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("★★★ 建单事务回滚：占的名额放开")
    void rolledBackOrderReleases() {
        String card = limited(1, null).cardNo();
        new TransactionTemplate(mainTx).executeWithoutResult(tx -> {
            ordered(order, user, 1);
            tx.setRollbackOnly();
        });
        assertThat(cards.get(entity, card).heldCount()).isZero();
        ordered("B-" + order, user, 1);
    }

    @Test
    @DisplayName("★★ 占了名额而订单没落库的，到时放开；还没付款的单继续占着")
    void recoveryAsksTheOrder() {
        String card = limited(5, null).cardNo();
        ordered(order, user, 1);
        ordered("B-" + order, user, 2);
        when(orders.find("B-" + order)).thenReturn(null);
        member.update("UPDATE pmt_reservation SET deadline='2020-01-01 00:00:00' WHERE entity_no=?", entity);
        sales.recoverPending(100);
        assertThat(cards.get(entity, card).heldCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("★★ 上限改不到已卖出加占住的以下，也改不到已有人买到的张数以下；可以改回不限")
    void limitsCannotGoBelowTaken() {
        String card = limited(5, 3).cardNo();
        ordered(order, user, 2);
        refused(() -> cards.update(entity, card, saveLimits(UNITS, 1, 3), "OP"), ErrorCode.COUPON_TOTAL_BELOW_ISSUED);
        refused(() -> cards.update(entity, card, saveLimits(UNITS, 5, 1), "OP"), ErrorCode.CONFLICT);
        TimesCardVO open = cards.update(entity, card, saveLimits(UNITS, null, null), "OP");
        assertThat(open.totalCount()).isNull();
        assertThat(open.perUserLimit()).isNull();
        assertThat(open.heldCount()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- 夹具

    private TimesCardVO limited(Integer total, Integer perUser) {
        return cards.create(entity, saveLimits(UNITS, total, perUser), "OP");
    }

    private TimesCardSaveCmd saveLimits(int units, Integer total, Integer perUser) {
        return new TimesCardSaveCmd("护理次卡", sku, units, "RELATIVE", 365, null, null, List.of(), List.of(), total,
                perUser, null);
    }

    /** 建单：订单行落库后占名额 */
    private void ordered(String orderNo, String userNo, int qty) {
        stub(orderNo, userNo, qty, 0, false, 0L);
        sales.hold(orderNo);
    }

    private String sold() {
        define(List.of(), List.of());
        paid(1);
        return held().getFirst().cardNo();
    }

    private TimesCardVO define(List<String> storeNos, List<String> goodsNos) {
        return cards.create(entity, save(UNITS, storeNos, goodsNos), "OP");
    }

    private TimesCardSaveCmd save(int units, List<String> storeNos, List<String> goodsNos) {
        return new TimesCardSaveCmd("护理次卡", sku, units, "RELATIVE", 365, null, null, storeNos, goodsNos, null,
                null, null);
    }

    private void paid(int qty) {
        facts(qty, 0, false, paidAt());
        sales.sync(order);
    }

    private void facts(int qty, int refunded, boolean closed, long paidAt) {
        stub(order, user, qty, refunded, closed, paidAt);
    }

    private void stub(String orderNo, String userNo, int qty, int refunded, boolean closed, long paidAt) {
        when(orders.find(orderNo)).thenReturn(new OrderFact(orderNo, userNo, entity, store, paidAt(), paidAt, closed,
                List.of(new CardLine("1", sku, qty, refunded))));
    }

    private static long paidAt() {
        return System.currentTimeMillis();
    }

    private void skuOfType(String type) {
        doReturn(Map.of(sku, new SkuSnapshot(sku, "G-" + sku, entity, "护理次卡", null, null, type, null, 50_000L, 99,
                true, List.of(), null, null, null, null, null, store, null, 0L))).when(goods).snapshot(anyList());
    }

    private record Card(String cardNo, int totalUnits, int remainingUnits) {
    }

    private List<Card> held() {
        return member.query("SELECT instance_no, total_units, remaining_units FROM ent_instance"
                        + " WHERE entity_no=? AND user_no=? AND status='ACTIVE' ORDER BY id",
                (row, n) -> new Card(row.getString(1), row.getInt(2), row.getInt(3)), entity, user);
    }

    private RedeemResult use(String card, String key) {
        return consume(card, null, key);
    }

    private RedeemResult consume(String card, String goodsNo, String key) {
        return consume(store, card, goodsNo, key);
    }

    private RedeemResult consume(String storeNo, String card, String goodsNo, String key) {
        return redeems.redeem(new RedeemCommand(entity, storeNo, "OP",
                card.substring(EntInstance.STORE_CODE_PREFIX.length()), 1, goodsNo, key));
    }

    private long count(String sql, Object arg) {
        return member.queryForObject(sql, Long.class, arg);
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
