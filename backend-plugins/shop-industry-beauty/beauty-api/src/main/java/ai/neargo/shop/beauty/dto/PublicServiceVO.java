package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * Current store quote plus published service notices; it grants no booking or billing authority.
 *
 * @param spec 规格名，没有规格时为空
 */
public record PublicServiceVO(String storeNo, String skuNo, String goodsNo, String title, String cover,
        long priceMinor, String definitionVersionNo, PublishServiceDefinitionVersionReq.Duration duration,
        List<String> notes, PublicStoreVO store, ServiceSalesVO sales, String spec) {
    public PublicServiceVO { notes = List.copyOf(notes); }
}
