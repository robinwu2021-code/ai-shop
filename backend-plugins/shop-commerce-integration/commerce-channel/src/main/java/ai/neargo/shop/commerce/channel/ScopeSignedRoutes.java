package ai.neargo.shop.commerce.channel;

import ai.neargo.shop.spi.commerce.ChannelFulfillmentTriggerInternalApi;

import java.util.Set;

/** 商城接入出站时允许签 SYSTEM 凭证的路径，按对方是谁分组；不在表里的请求发不出去。 */
final class ScopeSignedRoutes {
    /** 对方是餐饮。 */
    static final Set<String> FOOD =
            Set.of(
                    "/internal/food/commerce/store-availability/capture",
                    "/internal/food/commerce/catalog/capture",
                    "/internal/food/commerce/sources/withdrawal",
                    "/internal/food/commerce/sources/disposition",
                    "/internal/food/commerce/sources/validate",
                    "/internal/food/commerce/sources/current",
                    "/internal/food/channel-orders/prepare",
                    "/internal/food/channel-orders/get",
                    "/internal/food/channel-orders/confirm",
                    "/internal/food/channel-orders/cancel",
                    "/internal/food/channel-source/capture",
                    "/internal/food/channel-source/collection",
                    "/internal/food/channel-source/acceptance",
                    "/internal/food/channel-source/withdrawal",
                    "/internal/food/channel-source/demand",
                    "/internal/food/channel-fulfillment/capture");

    /** 对方是平台里的零售，用零售自己的密钥。 */
    static final Set<String> RETAIL =
            Set.of(
                    "/internal/retail/commerce/store-availability/capture",
                    "/internal/retail/channel-orders/prepare",
                    "/internal/retail/channel-orders/get",
                    "/internal/retail/channel-orders/confirm",
                    "/internal/retail/channel-orders/cancel",
                    "/internal/retail/channel-source/capture",
                    "/internal/retail/channel-source/collection",
                    "/internal/retail/channel-source/acceptance",
                    "/internal/retail/channel-source/withdrawal",
                    "/internal/retail/channel-source/demand");

    /** 对方是商城接入自己的履约触发入口。 */
    static final Set<String> FULFILLMENT_TRIGGER =
            Set.of(ChannelFulfillmentTriggerInternalApi.PATH);

    private ScopeSignedRoutes() {}
}
