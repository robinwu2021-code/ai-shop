package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店 SKU：这家店对某个 SKU 的门店价、是否在售和常规可售量；各店的差异放这里
 *
 * <p>表 {@code prd_store_sku}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_store_sku")
public class PrdStoreSku extends BaseEntity {

    /** 门店编号 */
    private String storeNo;

    /** SKU 编号 */
    private String skuNo;

    /** 所属主体（冗余，按商家查各店时免连表） */
    private String entityNo;

    /** 市场码，与 SKU 同一套，决定币种 */
    private String market;

    /** 这家店的售价（最小货币单位）；无行回退 SKU 默认价 */
    private Long price;

    /** 这家店的划线价；空表示用 SKU 的划线价 */
    private Long originPrice;

    /** 这家店是否在售该 SKU：1 在售 / 0 停售 */
    private Integer onSale;

    /** 这家店的常规可售量；空表示按可售量规则从库存库换算（只由库存端口写，整行更新不回写） */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer sellableQty;

    /** 已被下单锁住、未支付的量（只由库存端口写，整行更新不回写） */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer lockedQty;
}
