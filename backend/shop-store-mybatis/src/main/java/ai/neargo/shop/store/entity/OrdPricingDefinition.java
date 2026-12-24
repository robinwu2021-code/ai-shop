package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 计价定义：行业模板、门店配置、费用规则、人工改价权限，用类型和范围区分；每行一版，报价记下用的是哪一版
 *
 * <p>表 {@code ord_pricing_definition}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_pricing_definition")
public class OrdPricingDefinition extends BaseEntity {

    /** 定义编号：系统生成，同一定义的各版共用 */
    private String templateNo;

    /** 版本号，同一定义内从 1 递增 */
    private Long versionNo;

    /** 这一版的编号，报价头的 store_revision_no、template_revision_no 存的就是它 */
    private String revisionNo;

    /** 版本状态：DRAFT 草稿、ACTIVE 生效、DISABLED 停用；同一范围至多一版 ACTIVE */
    private String status;

    /** 生效的那一版 = 1，其余为空；配合唯一键保证同一范围至多一版生效（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Integer activeFlag;

    /** 生效开始时间 */
    private LocalDateTime effectiveFrom;

    /** 生效结束时间；空表示长期 */
    private LocalDateTime effectiveTo;

    /** 定义类型：TEMPLATE 行业计价模板、STORE_CONFIG 门店计价配置、FEE_RULE 费用规则（服务费、餐位费、包装费）、FREIGHT 运费模板、MANUAL_PRICE 人工改价权限 */
    private String definitionKind;

    /** 适用范围：PLATFORM 平台、INDUSTRY 行业、ENTITY 商家主体、STORE 门店 */
    private String scopeType;

    /** 适用行业：RETAIL 零售、FOOD 餐饮、BEAUTY 美业；不分行业为空串 */
    private String industryCode;

    /** 适用商家主体编号；范围不到主体为空串 */
    private String entityNo;

    /** 适用门店编号；范围不到门店为空串 */
    private String storeNo;

    /** 范围内的业务码：模板编码、费用规则号；门店配置为空串 */
    private String templateCode;

    /** 定义名称 */
    private String name;

    /** 门店配置所基于的模板定义编号 */
    private String baseDefinitionNo;

    /** 门店配置所基于的模板版本号 */
    private Long baseVersionNo;

    /** 定义内容：模板规则、门店覆盖项与生效结果、费用规则、改价额度等，按类型各有结构 */
    private String content;

    /** 内容结构版本 */
    private Integer schemaVersion;

    /** 计价引擎规格版本 */
    private String engineSpecVersion;

    /** 规则目录版本（64 位摘要） */
    private String ruleCatalogVersion;

    /** 金额类内容的币种 */
    private String currency;

    /** 是否默认（运费模板）：1 是、0 否；默认的不能停用 */
    private Integer isDefault;

    /** 上一版本号 */
    private Long previousVersionNo;

    /** 若本版为回滚生成，记回滚自哪一版 */
    private Long rollbackFromVersionNo;

    /** 平台初始种子版本（行业模板首次下发时） */
    private String seedVersion;

    /** 发布时间 */
    private LocalDateTime publishedAt;

    /** 发布人编号 */
    private String publishedBy;

    /** 发布说明 */
    private String publishReason;
}
