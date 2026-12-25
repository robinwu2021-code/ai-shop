package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * Public frontage and effective notices only; no internal owner, audit, permission or capacity evidence.
 *
 * @param currency 价格的币种，取主体所在市场，与收银同源
 * @param timezone 门店当地时区，页面显示时间用它；{@code catalog.timezone} 只管售卖时段
 * @param phone    店主填的对外电话；没填为空
 */
public record PublicStoreVO(String storeNo, String name, String logo, String status, String openHours,
        String address, String policyVersionNo, OffsetDateTime validFrom,
        PublishStorePolicyVersionReq.Policy policy, PublicSalesCatalogVO catalog,
        String currency, String timezone, String phone) { }
