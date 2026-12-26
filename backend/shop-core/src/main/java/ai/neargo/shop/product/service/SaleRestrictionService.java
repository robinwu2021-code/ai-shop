package ai.neargo.shop.product.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 门店设置临时停售与限量（TDD-限量与临时停售 §2.6）。商品不在这家店的回 NOT_FOUND。
 * 只管对所有来源与履约都生效的规则；只对某渠道生效的（餐饮会设）不列出、不改动、不解除。
 */
public interface SaleRestrictionService {

    /** 本店没过期的停售与限量，含之后几天的限量 */
    List<RestrictionVO> list(String entityNo, String storeNo);

    /** 从现在起停售；已经在停的改到期时刻与原因。expiresAt 空 = 直到手动解除 */
    void pause(String entityNo, String storeNo, String skuNo, Instant expiresAt, String reason);

    /** 解除停售；本来没停也成功 */
    void resume(String entityNo, String storeNo, String skuNo);

    /** 设某天的限量；已经设过的只改数量，已卖的保留。day 空 = 今天，不能是过去 */
    void limit(String entityNo, String storeNo, String skuNo, int quantity, LocalDate day, String reason);

    /** 解除某天的限量；本来没设也成功 */
    void unlimit(String entityNo, String storeNo, String skuNo, LocalDate day);

    /**
     * @param mode         SOLD_OUT 停售 / QUOTA 限量
     * @param title        商品已不在本店时为空
     * @param businessDate 限量算哪一天的；停售为空
     * @param expiresAt    空 = 直到手动解除
     * @param limitQty     停售为空；soldQty、leftQty 同
     */
    record RestrictionVO(String mode, String skuNo, String goodsNo, String title, String spec,
                         LocalDate businessDate, Instant startsAt, Instant expiresAt,
                         Integer limitQty, Integer soldQty, Integer leftQty, String reason) {
    }
}
