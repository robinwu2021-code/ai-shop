package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 商品修订：商品每次修改的草稿、审核与发布版本
 *
 * <p>表 {@code prd_goods_revision}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_goods_revision")
public class PrdGoodsRevision extends BaseEntity {

    /** 商品编号 */
    private String goodsNo;

    /** 经营主体号 */
    private String entityNo;

    /** 修订号：同一商品内自增（服务项目的规则版本即此号） */
    private Integer revisionNo;

    /** 这一版基于哪一版（上一个线上修订号） */
    private Integer baseRevision;

    /** 编辑开始时线上商品的版本；发布时与线上对不上即有人中途改过，拒绝发布 */
    private Long baseGoodsVersion;

    /** 整份商品保存内容的 JSON 快照，含行业扩展内容（如美业时长快照、前后缓冲、步骤模板、注意事项） */
    private String payload;

    /** 快照结构版本，用于解析旧快照 */
    private Integer payloadSchemaVersion;

    /** 改了哪几项的可读摘要，字段标签用顿号连接 */
    private String changeSummary;

    /** 录入方式：MANUAL 手填 / QUICK_TEXT 快速录入 / ZIP 压缩包 / IMAGE 图片识别 */
    private String entrySource;

    /** 修订状态：EDITING 编辑中 / SUBMITTED 已提交待审 / ONLINE 线上在售 / SUPERSEDED 已被替换 / REJECTED 已驳回 */
    private String status;

    /** 送审的审核单号 */
    private String reviewNo;

    /** 驳回原因 */
    private String rejectReason;

    /** 发布人 */
    private String publishedBy;

    /** 发布时间 */
    private LocalDateTime publishedAt;
}
