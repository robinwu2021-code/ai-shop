package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 套餐可选项：每组里可以选哪些 SKU、默认数量、是否加价
 *
 * <p>表 {@code prd_bundle_choice}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_bundle_choice")
public class PrdBundleChoice extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 可选项编号 */
    private String choiceNo;

    /** 所属套餐分组 */
    private String groupNo;

    /** 可选的成员 SKU（组合加料时为单项加料 SKU） */
    private String skuNo;

    /** 每选一次计入的份数（组合加料的每组合用量也记在这里） */
    private BigDecimal unitsPerPick;

    /** 本项最少选几次 */
    private BigDecimal minQty;

    /** 本项最多选几次 */
    private BigDecimal maxQty;

    /** 默认选几次 */
    private BigDecimal defaultQty;

    /** 计价方式：INCLUDED 含在套餐价内 / ADD_SKU 按成员 SKU 价加收 / DIFF_BASE 按与基准 SKU 的差价加收 */
    private String priceMode;

    /** 组内展示顺序 */
    private Integer sortNo;
}
