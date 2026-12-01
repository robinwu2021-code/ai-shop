package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * SKU 条码：一个 SKU 可以有多个条码，记码的类型（单品码、箱码）与换算数量
 *
 * <p>表 {@code prd_sku_barcode}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_sku_barcode")
public class PrdSkuBarcode extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 所属商品编号 */
    private String goodsNo;

    /** 所属 SKU 编号 */
    private String skuNo;

    /** 条码内容 */
    private String barcode;

    /** 码制：EAN13 / UPC / ITF14 箱码常用 / STORE 店内自编码 / PLU 称重秤码 */
    private String barcodeType;

    /** 包装层级：UNIT 单品码 / INNER 中包码 / CASE 箱码 */
    private String packLevel;

    /** 一个此码代表多少个 SKU 计量单位（单品码为 1） */
    private BigDecimal packQty;

    /** 是否主码：1 是（与 SKU 上的主条码一致）/ 0 否 */
    private Integer isPrimary;

    /** 来源：MANUAL 商家录入 / STD 标准品带入 / ERP 外部系统同步 */
    private String source;

    /** 状态：ACTIVE 有效 / DISABLED 停用 */
    private String status;
}
