package ai.neargo.shop.spi.product;

import java.math.BigDecimal;
import java.util.List;

/**
 * 按码找商品（TDD-按码找商品 §2.3）：条码、商家货号、SKU 编号一个入口。收银扫码、收货盘点、渠道配对找候选共用。
 *
 * <p>秤码还没有约定，暂不解析；定了之后加一种 {@link CodeKind} 和重量、金额字段，现有字段不变。
 */
public interface SkuCodeLookupPort {

    /**
     * @param storeNo 站在哪家店：只看这家店的商品，售价、库存、在售都按这家店
     * @param code    扫到或录入的原始码，前后空格不计
     */
    Lookup find(String entityNo, String storeNo, String code);

    /**
     * 查码的结果。查不到也是正常结果，不抛异常。
     *
     * @param items {@code FOUND} 恰好一个；{@code MULTIPLE} 全部候选，条码命中的在前；
     *              {@code NOT_SOLD_HERE} 本店未在售的那几件，只有别家店有时为空；{@code NOT_FOUND} 为空
     */
    record Lookup(String code, Result result, List<Item> items) {
    }

    enum Result {
        /** 恰好一个在售 */
        FOUND,
        /** 两个以上在售，要人挑 */
        MULTIPLE,
        /** 主体里有这个码，但本店没有在售的 */
        NOT_SOLD_HERE,
        /** 主体里没有这个码 */
        NOT_FOUND
    }

    enum CodeKind {
        /** 条码（主码、副码、箱码） */
        BARCODE,
        /** 商家自编货号 */
        ITEM_CODE,
        /** SKU 编号：没条码的商品，价签上印的就是它 */
        SKU_NO
    }

    /**
     * @param barcodeType 码制；没填过或不是条码命中时为空
     * @param packLevel   包装层级；不是条码命中时为空
     * @param packQty     一个此码代表几个 SKU 计量单位；单品码、货号、SKU 编号都是 1
     * @param primary     命中的是不是主码；不是条码命中时为空
     * @param price       一个计量单位在本店的目录价（最小货币单位）；会员价与活动由算价接口算
     * @param stock       本店可售数
     * @param status      商品在本店的状态词，同商家商品列表
     * @param salePaused    本店临时停售中；商品仍在架，下单会被拒
     * @param saleLimitLeft 本店今天的限量还剩几件；没设限量为空
     */
    record Item(CodeKind codeKind, String barcodeType, String packLevel, BigDecimal packQty, Boolean primary,
                String skuNo, String goodsNo, String title, String cover, String type, List<String> optionValues,
                String saleUnit, Boolean weighed, long price, int stock, boolean onSale, String status,
                boolean salePaused, Integer saleLimitLeft) {
    }
}
