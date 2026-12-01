package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.service.MerchantGoodsService.Sku;
import ai.neargo.shop.store.entity.PrdSku;

/** SKU 行上的可选列：不传 = 不改，传 0 或空串 = 清空；划线价不能低于售价。 */
final class SkuFields {

    private SkuFields() {
    }

    static void apply(PrdSku row, Sku sku, long price) {
        if (sku.originPrice() != null) {
            if (sku.originPrice() > 0 && sku.originPrice() < price) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            row.setOriginPrice(sku.originPrice() <= 0 ? null : sku.originPrice());
        }
        if (sku.nominalGram() != null) {
            row.setNominalGram(sku.nominalGram() <= 0 ? null : sku.nominalGram());
        }
        if (sku.costPrice() != null) {
            row.setCostPrice(sku.costPrice() <= 0 ? null : sku.costPrice());
        }
        row.setBarcode(blankToNull(sku.barcode(), row.getBarcode()));
        row.setMerchantSkuCode(blankToNull(sku.merchantSkuCode(), row.getMerchantSkuCode()));
        row.setSaleUnit(blankToNull(sku.saleUnit(), row.getSaleUnit()));
    }

    static String blankToNull(String incoming, String current) {
        if (incoming == null) {
            return current;
        }
        String v = incoming.trim();
        return v.isEmpty() ? null : v;
    }
}
