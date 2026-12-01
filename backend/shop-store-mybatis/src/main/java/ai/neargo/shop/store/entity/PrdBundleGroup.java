package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 套餐分组：一个套餐 SKU 由哪几组构成，每组最少最多选几样
 *
 * <p>表 {@code prd_bundle_group}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_bundle_group")
public class PrdBundleGroup extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 套餐分组编号 */
    private String groupNo;

    /** 所属套餐 SKU */
    private String bundleSkuNo;

    /** 分组名，如主食、饮品 */
    private String name;

    /** 本组最少选几份 */
    private BigDecimal minQty;

    /** 本组最多选几份 */
    private BigDecimal maxQty;

    /** 计差价的基准 SKU */
    private String baseSkuNo;

    /** 展示顺序 */
    private Integer sortNo;
}
