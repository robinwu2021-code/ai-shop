package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 标准品：平台维护的商品模板，按条码唯一，没有价格、不上下架；商家扫码建品时从它复制
 *
 * <p>表 {@code prd_standard_goods}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_standard_goods")
public class PrdStandardGoods extends BaseEntity {

    /** 标准品编号 */
    private String stdNo;

    /** 商品条码（GS1）；散装、现做、服务类没有，可空 */
    private String barcode;

    /** 所属平台类目，商品形态由它派生 */
    private String categoryNo;

    /** 标准标题，商家复制后可改 */
    private String title;

    /** 标题多语言（JSON） */
    private String titleI18n;

    /** 副标题 */
    private String subtitle;

    /** 封面图地址 */
    private String cover;

    /** 图片地址（JSON 数组） */
    private String images;

    /** 规格维度与取值（JSON，必须带取值编码） */
    private String specGroups;

    /** 搜索用别名，空格分隔 */
    private String keywords;

    /** 来源：OPS 运营手工 / OFF Open Food Facts（需署名）/ MERCHANT 商家商品沉淀 */
    private String source;

    /** 被商家引用建品的次数，仅供运营排序 */
    private Integer refCount;

    /** 状态：ACTIVE 可引用 / ARCHIVED 已归档 */
    private String status;
}
