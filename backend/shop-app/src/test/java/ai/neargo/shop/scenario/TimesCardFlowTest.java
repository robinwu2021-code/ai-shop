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
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.promotion.service.TimesCardTemplateService;
import ai.neargo.shop.spi.marketing.TimesCardPort;
import ai.neargo.shop.spi.marketing.TimesCardPort.Card;
import ai.neargo.shop.spi.marketing.TimesCardPort.Use;
import ai.neargo.shop.spi.marketing.TimesCardPort.Used;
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

/** 次卡从定义、售卖到扣次、退次（TDD-次卡定义售卖扣次退次）。订单现状与商品用替身，卡落真库。 */
@SpringBootTest
@ActiveProfiles("test")
class TimesCardFlowTest {

    private static final int UNITS = 5;
    private static int seq;

    @Autowired private TimesCardTemplateService cards;
    @Autowired private TimesCardSaleService sales;
    @Autowired private TimesCardPort port;
    @Autowired private CouponRedeemService redeems;
    @Autowired private JdbcTemplate main;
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
    @DisplayName("★★★ 整单退：没用过的收回，重复的退款事件不多收")
    void fullRefundRevokesUnusedCards() {
        TimesCardVO card = define(List.of(), List.of());
        paid(2);
        sales.requireRefundable(order, Map.of());

        facts(2, 0, true, paidAt());
        sales.sync(order);
        sales.sync(order);
        assertThat(held()).isEmpty();
        assertThat(cards.get(entity, card.cardNo()).soldCount()).isZero();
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
    @DisplayName("★★★ 用过的卡不能直接退：整单退拒绝，按件退只能退没用过的；撤销扣次后又能退")
    void usedCardBlocksRefund() {
        define(List.of(), List.of());
        paid(2);
        Used used = use(held().getFirst().cardNo(), "K1");

        refused(() -> sales.requireRefundable(order, Map.of()), ErrorCode.TIMES_CARD_USED);
        refused(() -> sales.requireRefundable(order, Map.of("1", 2)), ErrorCode.TIMES_CARD_USED);
        sales.requireRefundable(order, Map.of("1", 1));
        sales.requireRefundable(order, Map.of("9", 3));

        redeems.cancel(entity, store, used.usageNo(), "OP");
        sales.requireRefundable(order, Map.of());
    }

    // ---------------------------------------------------------------- 扣次与退回

    @Test
    @DisplayName("★★★ 同一请求只扣一次，返回同一条使用记录；换个请求再扣一次")
    void sameRequestUsesOnce() {
        String card = sold();
        Used first = use(card, "K1");
        Used again = use(card, "K1");
        assertThat(again.repeated()).isTrue();
        assertThat(again.usageNo()).isEqualTo(first.usageNo());
        assertThat(again.remainingUnits()).isEqualTo(UNITS - 1);
        assertThat(use(card, "K2").remainingUnits()).isEqualTo(UNITS - 2);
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
    @DisplayName("★★★ 业务单取消退回次数，重复取消只退一次；别的单扣的不动")
    void giveBackOnce() {
        String card = sold();
        use(card, "SVC-1");
        use(card, "SVC-2");
        assertThat(port.giveBack(entity, TimesCardPort.SOURCE_SERVICE, "SVC-1")).isTrue();
        port.giveBack(entity, TimesCardPort.SOURCE_SERVICE, "SVC-1");
        assertThat(held().getFirst().remainingUnits()).isEqualTo(UNITS - 1);
        assertThat(port.giveBack(entity, TimesCardPort.SOURCE_SERVICE, "NOPE")).isFalse();
    }

    @Test
    @DisplayName("★★★ 限定门店的卡：别家店查不到、扣不了；撤销也只能在扣次的那家店")
    void storeLimitedCardStaysInItsStore() {
        define(List.of(store), List.of());
        paid(1);
        String card = held().getFirst().cardNo();
        assertThat(port.cards(entity, otherStore, user, null)).isEmpty();
        refused(() -> port.consume(new Use(entity, otherStore, "OP", card, 1, null, "K1",
                TimesCardPort.SOURCE_SERVICE, "K1")), ErrorCode.COUPON_STORE_MISMATCH);
        Used used = use(card, "K2");
        refused(() -> redeems.cancel(entity, otherStore, used.usageNo(), "OP"), ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("★★ 限定商品的卡：用在别的商品上拒绝")
    void goodsLimitedCard() {
        define(List.of(), List.of("G-A", "G-B"));
        paid(1);
        String card = held().getFirst().cardNo();
        refused(() -> consume(card, "G-C", "K1"), ErrorCode.TIMES_CARD_GOODS_MISMATCH);
        refused(() -> consume(card, null, "K2"), ErrorCode.TIMES_CARD_GOODS_MISMATCH);
        assertThat(consume(card, "G-A", "K3").remainingUnits()).isEqualTo(UNITS - 1);
        assertThat(port.cards(entity, store, user, "G-C")).isEmpty();
        assertThat(port.cards(entity, store, user, "G-B")).hasSize(1);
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

    // ---------------------------------------------------------------- 夹具

    private String sold() {
        define(List.of(), List.of());
        paid(1);
        return held().getFirst().cardNo();
    }

    private TimesCardVO define(List<String> storeNos, List<String> goodsNos) {
        return cards.create(entity, save(UNITS, storeNos, goodsNos), "OP");
    }

    private TimesCardSaveCmd save(int units, List<String> storeNos, List<String> goodsNos) {
        return new TimesCardSaveCmd("护理次卡", sku, units, "RELATIVE", 365, null, null, storeNos, goodsNos, null);
    }

    private void paid(int qty) {
        facts(qty, 0, false, paidAt());
        sales.sync(order);
    }

    private void facts(int qty, int refunded, boolean closed, long paidAt) {
        when(orders.find(order)).thenReturn(new OrderFact(order, user, entity, store, paidAt(), paidAt, closed,
                List.of(new CardLine("1", sku, qty, refunded))));
    }

    private static long paidAt() {
        return System.currentTimeMillis();
    }

    private void skuOfType(String type) {
        doReturn(Map.of(sku, new SkuSnapshot(sku, "G-" + sku, entity, "护理次卡", null, null, type, null, 50_000L, 99,
                true, List.of(), null, null, null, null, null, store, null, 0L))).when(goods).snapshot(anyList());
    }

    private List<Card> held() {
        return port.cards(entity, store, user, null);
    }

    private Used use(String card, String key) {
        return consume(card, null, key);
    }

    private Used consume(String card, String goodsNo, String key) {
        return port.consume(new Use(entity, store, "OP", card, 1, goodsNo, key, TimesCardPort.SOURCE_SERVICE, key));
    }

    private long count(String sql, Object arg) {
        return member.queryForObject(sql, Long.class, arg);
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
