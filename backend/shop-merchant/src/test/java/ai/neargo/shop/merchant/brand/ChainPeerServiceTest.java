package ai.neargo.shop.merchant.brand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.chain.ChainPeerService;
import ai.neargo.shop.merchant.chain.ChainPeerService.PeerStockQuery;
import ai.neargo.shop.merchant.chain.impl.ChainPeerServiceImpl;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.trade.TradeStatsPort;
import ai.neargo.shop.spi.trade.TradeStatsPort.StoreTotal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * AC12 门店侧：当前门店所在连锁与同连锁他店（09-API设计 §5.2）。
 *
 * <p>只看本连锁成员；今日数字只在两家都是直营时给；数字与库存都经交易 / 商品端口取。
 */
class ChainPeerServiceTest {

    private ChainOpsFixture x;
    private TradeStatsPort trade;
    private GoodsQueryPort goods;
    private ChainPeerService peers;

    @BeforeEach
    void setUp() throws Exception {
        x = new ChainOpsFixture();
        trade = mock(TradeStatsPort.class);
        goods = mock(GoodsQueryPort.class);
        when(trade.storeTotalsOf(any(), anyCollection())).thenReturn(List.of(new StoreTotal("S3", "E1", 3500, 2, 0)));
        peers = new ChainPeerServiceImpl(x.f.repo, x.resolver, trade, goods);
    }

    private static void code(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static SkuSnapshot sku(String skuNo, String entity, int available) {
        return new SkuSnapshot(skuNo, "G" + skuNo, entity, "商品" + skuNo, null, "500g", null, null, 1000, available, true,
                List.of(), null, null, null, null, null, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void overviewGivesChainRefAndPeersWithSalesOnlyBetweenDirectStores() {
        var overview = peers.overview(x.f.owner, "S1");
        var chain = (Map<String, Object>) overview.get("chain");
        assertThat(chain).containsEntry("chainNo", x.chain).containsEntry("chainEntityNo", "E1")
                .containsEntry("ownership", "DIRECT").containsEntry("clearingRequired", false);
        assertThat((Map<String, Object>) chain.get("brand")).containsKey("brandNo").containsEntry("name", "下发连锁品牌");
        var list = (List<Map<String, Object>>) overview.get("peers");
        assertThat(list).extracting(p -> p.get("storeNo")).containsExactly("S2", "S3", "S4", "S5");
        var s3 = list.stream().filter(p -> "S3".equals(p.get("storeNo"))).findFirst().orElseThrow();
        assertThat(s3).containsEntry("todaySales", 3500L).containsEntry("ownership", "DIRECT");
        assertThat((Map<String, Object>) s3.get("state")).containsEntry("lifecycle", "ACTIVE").containsEntry("acceptingOrders", true);
        var s5 = list.stream().filter(p -> "S5".equals(p.get("storeNo"))).findFirst().orElseThrow();
        assertThat(s5).containsEntry("todaySales", 0L);
        assertThat((Map<String, Object>) s5.get("state")).containsEntry("businessState", "PAUSED").containsEntry("acceptingOrders", false);
        var s2 = list.stream().filter(p -> "S2".equals(p.get("storeNo"))).findFirst().orElseThrow();
        assertThat(s2).containsEntry("ownership", "FRANCHISE").doesNotContainKey("todaySales");
        // 加盟店的营业额不进查询
        ArgumentCaptor<Collection<String>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(trade).storeTotalsOf(any(), asked.capture());
        assertThat(asked.getValue()).doesNotContain("S2");
    }

    @Test
    void franchiseStoreSeesNoSalesOfOthers() {
        @SuppressWarnings("unchecked") var list = (List<Map<String, Object>>) peers.overview(x.f.owner, "S2").get("peers");
        assertThat(list).allSatisfy(p -> assertThat(p).doesNotContainKey("todaySales"));
    }

    @Test
    void storeOutsideAnyChainHasNoOverview() {
        code(() -> peers.overview(x.f.owner, "S6"), ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
    }

    @Test
    void peerShowsStateNumbersAndLowStockOnlyInsideTheChain() {
        when(goods.lowStockCount("E1", "S3", ChainPeerServiceImpl.LOW_STOCK_THRESHOLD)).thenReturn(4L);
        var peer = peers.peer(x.f.owner, "S1", "S3");
        assertThat(peer).containsEntry("storeNo", "S3").containsEntry("todaySales", 3500L).containsEntry("todayOrders", 2L)
                .containsEntry("lowStockCount", 4L);
        when(goods.lowStockCount("E2", "S2", ChainPeerServiceImpl.LOW_STOCK_THRESHOLD)).thenReturn(1L);
        assertThat(peers.peer(x.f.owner, "S1", "S2")).containsEntry("lowStockCount", 1L).doesNotContainKey("todaySales");
        code(() -> peers.peer(x.f.owner, "S1", "S6"), ErrorCode.CHAIN_PEER_NOT_IN_CHAIN);
    }

    @Test
    void peerStockReturnsOnlyThePeersOwnSkus() {
        when(goods.snapshot(eq(List.of("K1", "K2", "K3")), eq(Map.of("E1", "S3"))))
                .thenReturn(Map.of("K1", sku("K1", "E1", 7), "K2", sku("K2", "E9", 99)));
        var stock = peers.peerStock(x.f.owner, "S1", new PeerStockQuery("S3", List.of("K1", "K2", "K3")));
        assertThat(stock).singleElement().satisfies(s -> assertThat(s).containsEntry("code", "K1").containsEntry("available", 7));
        code(() -> peers.peerStock(x.f.owner, "S1", new PeerStockQuery("S6", List.of("K1"))), ErrorCode.CHAIN_PEER_NOT_IN_CHAIN);
    }
}
