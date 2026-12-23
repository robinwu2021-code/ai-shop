package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.trade.IndustryChannelOrderPort.Scope;
import ai.neargo.shop.spi.trade.IndustryChannelOrderSourcePort.Component;
import ai.neargo.shop.spi.trade.IndustryChannelOrderSourcePort.Data;
import ai.neargo.shop.spi.trade.IndustryChannelOrderSourcePort.Fulfillment;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 渠道单只收实物（TDD-付清后按商品种类交接 §2.5）。
 * 准备与接单两步都先过这道资格检查，再去读平台受理结果，所以拒绝发生在平台受理之前。
 */
class IndustryChannelGoodsKindTest {

    @ParameterizedTest
    @ValueSource(strings = {GoodsTypes.NORMAL, GoodsTypes.FRESH})
    @DisplayName("★★ 实物照收")
    void physicalGoodsPass(String type) {
        Map<String, SkuSnapshot> skus = eligibility(type);
        assertThat(skus).containsOnlyKeys("SKU");
    }

    @ParameterizedTest
    @ValueSource(strings = {GoodsTypes.SERVICE, GoodsTypes.CARD, GoodsTypes.VIRTUAL, ""})
    @DisplayName("★★ 服务、卡、虚拟商品、认不出种类的都拒绝")
    void everythingElseIsRefused(String type) {
        assertThatThrownBy(() -> eligibility(type)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("渠道单按组件算件数，按重量卖的算一件（TDD-限量与临时停售 §2.4）")
    void saleLinesCountPieces() {
        assertThat(IndustryChannelOrderCommitter.saleLines(order())).containsExactly(new SaleRestrictionPort.Line("SKU", "商品", 1));
    }

    private static Map<String, SkuSnapshot> eligibility(String type) {
        var owners = mock(MerchantScopeFactsPort.class);
        when(owners.entityActive("MAIN", "E1")).thenReturn(true);
        when(owners.storesOwned("MAIN", "E1", Set.of("S1"))).thenReturn(true);
        var stores = mock(StoreDirectoryPort.class);
        when(stores.cards(List.of("S1"))).thenReturn(Map.of("S1", new StoreDirectoryPort.StoreCard("S1", "店", "E1", null,
                "ACTIVE", true, null, null, null, null, 0, 0)));
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.find("E1")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E1", "商家", true, true,
                null, 0, 0, true, 0, false)));
        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU", new SkuSnapshot("SKU", "G", "E1", "商品", null,
                null, type, null, 100, 10, true, List.of(), null, null, null, null, null, "S1")));
        var service = new IndustryChannelOrderServiceImpl(null, null, null, null, null, owners, stores, merchants, goods,
                null, null, true);
        return ReflectionTestUtils.invokeMethod(service, "eligibility", order());
    }

    private static Data order() {
        var component = new Component("L1", null, "ITEM", "S-1", "C-1", null, "G", "SKU", "商品", null, null,
                BigDecimal.ONE, "PCS", 100, 0, 0, 100, null);
        return new Data(new Scope("MAIN", "E1", "S1"), "CHANNEL", "C1", 1, "I1", null, "X1", null, null, null, "TWD",
                null, null, Fulfillment.CHANNEL_DELIVERY, null, null, null, List.of(), List.of(component), null);
    }
}
