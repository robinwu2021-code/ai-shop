package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 交付要求：一个商品需要哪类资源、工位或角色，各几个、什么顺序
 *
 * <p>表 {@code prd_fulfillment_requirement}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_fulfillment_requirement")
public class PrdFulfillmentRequirement extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 交付要求编号 */
    private String requirementNo;

    /** 所属商品编号 */
    private String goodsNo;

    /** 适用的 SKU；空表示该商品全部 SKU */
    private String skuNo;

    /** 适用门店；空表示各店通用 */
    private String storeNo;

    /** 所属商品修订号，要求随商品修订一起发布 */
    private Integer revisionNo;

    /** 要求类型：ROLE 执行角色 / RESOURCE 资源（床位、房间、设备）/ STATION 制作工位 */
    private String requirementType;

    /** 需要的执行角色编码（如技师、厨师） */
    private String roleCode;

    /** 需要的资源类型 */
    private String resourceType;

    /** 制作工位编号 */
    private String stationNo;

    /** 工位任务：MAKE 制作 / ASSEMBLE 组装 / PACK 打包 */
    private String taskRole;

    /** 执行者须具备的技能项目（引用服务商品） */
    private String skillGoodsNo;

    /** 需要的数量 */
    private Integer qty;

    /** 任务顺序 */
    private Integer sequenceNo;

    /** 相对开始时刻的偏移（分钟） */
    private Integer offsetMin;

    /** 占用时长（分钟） */
    private Integer durationMin;

    /** 分配方式：SPECIFIED 指定 / ANY_QUALIFIED 任意合格者 */
    private String selectionRule;

    /** 所属服务定义版本（prd_service_definition）；服务的要求挂这一列，非服务为空 */
    private Integer definitionVersion;
}
