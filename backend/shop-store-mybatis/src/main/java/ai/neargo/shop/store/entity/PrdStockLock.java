package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 下单锁量：下单时先锁住数量，支付后扣减、取消后释放
 *
 * <p>表 {@code prd_stock_lock}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_stock_lock")
public class PrdStockLock extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 锁单号，等于订单号；QUOTA 行必须为空，库存按它找自己的行 */
    private String lockNo;

    /** 锁的对象：SELLABLE 门店可售量 / QUOTA 限量额度 */
    private String lockType;

    /** 锁的是哪家店；空表示主体级 */
    private String storeNo;

    /** 实际出货的门店 */
    private String sourceStoreNo;

    /** SKU 编号 */
    private String skuNo;

    /** QUOTA 时占用的限量规则编号 */
    private String restrictionNo;

    /** QUOTA 时占用的是哪一单：零售为门店订单号 */
    private String batchNo;

    /** 锁定数量 */
    private Integer qty;

    /** 是否占用预售额度：1 是，释放时回退已售 */
    private Integer presale;

    /** 所属的门店订单号；QUOTA 行必须为空 */
    private String fulfillmentRef;

    /** 状态：LOCKED 已锁 / CONFIRMED 支付后已扣减 / RELEASED 已释放 */
    private String status;

    /** 锁定时间 */
    private LocalDateTime lockedAt;

    /** 扣减或释放的时间 */
    private LocalDateTime settledAt;

    /** 来源清单摘要 */
    private String sourceManifestHash;

    /** 生命周期版本 */
    private Integer lifecycleVersion;

    /** 确认操作号 */
    private String confirmationOperationNo;

    /** 餐饮限量领用编号（并入） */
    private String claimNo;

    /** 限量占用的小数数量（称重菜）；空表示数量就是 qty */
    private BigDecimal claimQty;
}
