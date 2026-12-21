package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 分帐方案：一张门店订单（或到店单）怎么分开付
 *
 * <p>表 {@code ord_split_plan}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_split_plan")
public class OrdSplitPlan extends BaseEntity {

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 分摊的到店单号（餐饮结帐单号）；零售门店销售单为空 */
    private String checkNo;

    /** 分帐的门店订单号；零售门店销售单与餐饮结帐建的门店订单都写 */
    private String storeOrderNo;

    /** 已确认时 = 门店订单号，其余为空；配合唯一键保证一张门店订单只有一个已确认方案（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String activeStoreOrderNo;

    /** 分摊方案编号 */
    private String planNo;

    /** 状态：DRAFT 草稿、CONFIRMED 已确认、CANCELLED 已取消 */
    private String status;

    /** 分摊方式：BY_PERSON 按人均分、BY_AMOUNT 按金额、BY_LINE 按菜品/项目 */
    private String mode;

    /** 币种 */
    private String currency;

    /** 方案创建时的订单原始金额（分），不随后续已付变化 */
    private Long originalAmountMinor;

    /** 到店单内容摘要：确认后单据若有变动可据此识别方案已失效 */
    private String sourceHash;

    /** 方案内容摘要 */
    private String planHash;

    /** 创建方案时的到店单快照 */
    private String sourceSnapshot;

    /** 分摊结果快照（各份额摘要） */
    private String divisionSnapshot;

    /** 分摊方式参数快照（人数、各自金额、各自承担的行） */
    private String definitionSnapshot;

    /** 发起分摊的说明 */
    private String reason;

    /** 确认人编号 */
    private String confirmedBy;

    /** 取消人编号 */
    private String cancelledBy;

    /** 取消原因 */
    private String cancellationReason;

    /** 确认时实际参与分摊的金额（分） */
    private Long effectiveAmountMinor;
}
