package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdSkuBarcode;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 码 → 谁在用：要连商品取归属门店，还要排除已退役的 SKU，条件查询表达不了。 */
public interface SkuBarcodeSqlMapper extends ProductTableMapper<PrdSkuBarcode> {

    /** 一个在用的码；storeNo 为空 = 商品没有归属门店，算每家店都有 */
    record Holder(String barcode, String barcodeType, String packLevel, BigDecimal packQty, Integer isPrimary,
                  String skuNo, String goodsNo, String storeNo) {
    }

    @Select("""
            <script>
            SELECT b.barcode, b.barcode_type, b.pack_level, b.pack_qty, b.is_primary, b.sku_no, g.goods_no, g.store_no
              FROM prd_sku_barcode b
              JOIN prd_goods g ON g.goods_no=b.goods_no AND g.entity_no=b.entity_no AND g.deleted=0
             WHERE b.entity_no=#{entity} AND b.deleted=0
               AND b.status='${@ai.neargo.shop.product.policy.SkuBarcodes@ACTIVE}'
               AND b.barcode IN <foreach collection="codes" item="c" open="(" separator="," close=")">#{c}</foreach>
               AND EXISTS (SELECT 1 FROM prd_sku s WHERE s.sku_no=b.sku_no AND s.entity_no=b.entity_no AND s.deleted=0)
             ORDER BY b.id
            </script>
            """)
    List<Holder> holders(@Param("entity") String entity, @Param("codes") Collection<String> codes);
}
