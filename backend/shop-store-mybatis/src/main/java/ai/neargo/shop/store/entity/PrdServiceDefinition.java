package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 服务定义：服务做这一档要多久、前后缓冲、步骤、注意事项；商品默认行加按 SKU 的覆盖行，有自己的版本号，与商品修订脱钩
 *
 * <p>表 {@code prd_service_definition}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_service_definition")
public class PrdServiceDefinition extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 门店编号，与服务商品的门店一致；空表示主体下各店共用的商品 */
    private String storeNo;

    /** 服务商品编号 */
    private String goodsNo;

    /** SKU 编号；空串表示商品默认行，非空表示这个 SKU 与默认不同的定义 */
    private String skuNo;

    /** 服务定义版本：同一商品内自增，与商品修订号无关；预约项目行、服务任务记的就是它 */
    private Integer definitionVersion;

    /** 服务时长（分钟）；默认行的时长镜像到 prd_goods.duration_min */
    private Integer durationMin;

    /** 服务前缓冲（分钟）：占资源、不计服务时长 */
    private Integer bufferBeforeMin;

    /** 服务后缓冲（分钟）：占资源、不计服务时长 */
    private Integer bufferAfterMin;

    /** 服务步骤模板（JSON 数组）；覆盖行为空表示沿用默认行 */
    private String steps;

    /** 注意事项（JSON 字符串数组）；覆盖行为空表示沿用默认行 */
    private String notes;

    /** 步骤与注意事项的结构版本 */
    private Integer schemaVersion;

    /** 本行内容摘要 */
    private String snapshotHash;

    /** 状态：ACTIVE 生效、INACTIVE 停用（以版本内默认行为准） */
    private String status;

    /** 发布方的操作号（如美业的发布请求）；同一操作重放返回同一版本 */
    private String sourceRef;

    /** 发布人 */
    private String publishedBy;

    /** 发布时间（UTC） */
    private LocalDateTime publishedAt;
}
