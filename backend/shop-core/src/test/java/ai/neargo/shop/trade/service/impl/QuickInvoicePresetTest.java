package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import org.junit.jupiter.api.Test;

class QuickInvoicePresetTest {
    @Test
    void onlyBlankQuickLinesUseDefaults() {
        var blank = new LineCmd("CUSTOM", null, 1, 100, null, null, null);
        assertThat(StoreOrderServiceImpl.needsQuickPreset("QUICK_PAY", blank)).isTrue();
        assertThat(StoreOrderServiceImpl.needsQuickPreset("NORMAL", blank)).isFalse();
        for (var other : java.util.List.of(
                new LineCmd("SKU", "S1", 1, 100, null, null, null),
                new LineCmd("CUSTOM", null, 1, 100, "餐點", null, null),
                new LineCmd("CUSTOM", null, 1, 100, null, "EXEMPT", null),
                new LineCmd("CUSTOM", null, 1, 100, null, null, "I1"))) {
            assertThat(StoreOrderServiceImpl.needsQuickPreset("QUICK_PAY", other)).isFalse();
        }
    }
}
