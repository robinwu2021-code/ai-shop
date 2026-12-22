package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.DishOfferFacts;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 套餐里可选的一道菜（或按差价计的基准菜）怎么显示。商品查不到时名称、规格为空；价格未知时金额、币种为空。
 * 不带库存数：菜单会进报价依据，别桌点单不该让已确认的报价失效。
 */
public record CatalogBundleSkuVO(
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String skuNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String goodsNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String title,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String spec,
        @JsonDeserialize(using=DishOfferFacts.MinorDeserializer.class) Long priceMinor,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String currency,
        boolean onSale, boolean restricted) { }
