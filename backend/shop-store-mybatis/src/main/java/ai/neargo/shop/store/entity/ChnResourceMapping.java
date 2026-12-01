package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 资源映射：本地的门店、目录、商品对应渠道上的哪个对象
 *
 * <p>表 {@code chn_resource_mapping}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("chn_resource_mapping")
public class ChnResourceMapping extends BaseEntity {

    /** 资源映射编号，业务唯一 */
    private String mappingNo;

    /** 商家经营主体编号 */
    private String entityNo;

    /** 本地门店编号 */
    private String storeNo;

    /** 所属渠道连接编号 */
    private String connectionNo;

    /** 本地对象类型：STORE 门店 / MENU 餐牌或目录 / CATEGORY 分类 / GOODS 商品 / SKU 规格 / OPTION 选配项 */
    private String objectType;

    /** 本地对象编号（门店号、餐牌号、商品号、SKU 号等，按 object_type 解释） */
    private String localRef;

    /** 渠道侧对象编号 */
    private String externalRef;

    /** 渠道侧对象身份的归一摘要，用于判重与唯一约束 */
    private String externalIdentityHash;

    /** 渠道侧对象身份明细（平台返回的标识组合） */
    private String externalIdentityJson;

    /** 映射状态：DRAFT 草稿 / ACTIVE 生效（须经平台权威验真）/ DISABLED 停用 */
    private String status;

    /** 最近一次与平台核对通过的时间 */
    private LocalDateTime lastVerifiedAt;

    /** 下次计划核对时间 */
    private LocalDateTime nextVerificationAt;
}
