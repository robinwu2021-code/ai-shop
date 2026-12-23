package ai.neargo.shop.promotion.service.impl;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PlatformSubsidyEventConsumerTest {

    private final PlatformSubsidyService subsidies = mock(PlatformSubsidyService.class);
    private final PlatformSubsidyEventConsumer consumer =
            new PlatformSubsidyEventConsumer(subsidies, JsonMapper.builder().build());

    @Test
    @DisplayName("★★ 付清、取消、门店退款、线上售后四种事件都核对到对的那一单")
    void everyEventPointsAtItsOrder() {
        consumer.consume("STORE_ORDER_PAID", "{\"storeOrderNo\":\"SO1\"}");
        verify(subsidies).reconcile("SO1", null);
        consumer.consume("STORE_ORDER_CANCELLED", "{\"storeOrderNo\":\"SO2\"}");
        verify(subsidies).reconcile("SO2", null);
        consumer.consume("STORE_ORDER_REFUNDED", "{\"storeOrderNo\":\"SO3\",\"refundNo\":\"RF3\"}");
        verify(subsidies).reconcile("SO3", "RF3");
        consumer.consume("AFTER_SALE_REFUNDED", "{\"subOrderNo\":\"SO4\",\"afterSaleNo\":\"AS4\"}");
        verify(subsidies).reconcile("SO4", "AS4");
    }
}
