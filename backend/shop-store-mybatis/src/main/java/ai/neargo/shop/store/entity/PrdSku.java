package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * SKU：具体可售的一款，带规格取值、默认价、税类、是否可参加促销
 *
 * <p>表 {@code prd_sku}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_sku")
public class PrdSku extends BaseEntity {

    /** SKU 编号 */
    private String skuNo;

    /** 所属商品编号 */
    private String goodsNo;

    /** 所属经营主体 */
    private String entityNo;

    /** SKU 类型：STANDARD 普通 / BUNDLE 套餐 / MODIFIER 加料或口味 / CARD 卡 */
    private String skuKind;

    /** 市场码，决定价格币种 */
    private String market;

    /** 规格取值文案（JSON 数组） */
    private String optionValues;

    /** 规格值编号（JSON 数组，与取值文案一一对应；未归一的位置为空） */
    private String optionValueNos;

    /** 规格展示文案，后端下发 */
    private String spec;

    /** 默认售价（最小货币单位） */
    private Long price;

    /** 划线价（最小货币单位）（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long originPrice;

    /** 成本价（最小货币单位），仅商家侧可见（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long costPrice;

    /** 税类编码，结算时决定税率 */
    private String taxClass;

    /** 是否可参加促销：1 可 / 0 不可 */
    private Integer promotionEligible;

    /** 标称重量（克）（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer nominalGram;

    /** 计量单位（件 / 斤 / kg / 份），区分称重与计件（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String saleUnit;

    /** 主条码（EAN-13 / UPC），可空；多条码见 SKU 条码表（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String barcode;

    /** 商家自有货号，对账用（允许清空：置 null 也要写进库） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String merchantSkuCode;

    /** 预售额度；0 表示不做预售 */
    private Integer presaleQuota;

    /** 预售期内已售量（锁定即计入，释放即回退）（只由库存端口写，整行更新不回写） */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer soldCount;

    /** 预售截单时间；空表示只靠额度封顶 */
    private LocalDateTime cutoffAt;

    /** 预售到货时间，截单必须早于它 */
    private LocalDateTime arriveAt;

    /** 套餐或加料配置版本，套餐分组与可选项变更时递增 */
    private Long configVersion;

    /** 卡类 SKU 绑定的支付库权益定义版本号 */
    private String entitlementVersionNo;

    /** 绑定时的权益规则快照，下单时冻结用 */
    private String entitlementRuleSnapshot;

    /** 每卖出一件发放的权益实例数 */
    private Integer entitlementUnits;

    /** SKU 状态：ACTIVE 可售 / DISABLED 停用 */
    private String status;
}
