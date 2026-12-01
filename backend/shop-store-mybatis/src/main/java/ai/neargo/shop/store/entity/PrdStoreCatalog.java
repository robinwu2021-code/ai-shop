package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店目录：一家店的一份在售清单，一家店可以有多份；带类型、生效日期、同时生效时的优先级、适用的下单来源和履约方式。不留历史版本，只有草稿、已发布、上一版，带版本号与发布时间供各端同步对齐
 *
 * <p>表 {@code prd_store_catalog}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_store_catalog")
public class PrdStoreCatalog extends BaseEntity {

    /** 商品经营主体 */
    private String entityNo;

    /** 所属门店 */
    private String storeNo;

    /** 目录编号，同一目录的草稿、已发布、上一版共用 */
    private String catalogNo;

    /** 本行（某一阶段）的业务键，条目与时段挂在它下面 */
    private String catalogVersionNo;

    /** 阶段：DRAFT 草稿 / PUBLISHED 已发布 / PREVIOUS 上一版；每个目录每种阶段至多一行 */
    private String stage;

    /** 发布版本号，每次发布加一，供各端同步对齐 */
    private Integer versionNo;

    /** 发布时间 */
    private LocalDateTime publishedAt;

    /** 目录名，如早餐、正餐、外卖 */
    private String name;

    /** 目录类型：STANDARD 常规 / TIME 时段 / SEASON 季节 / EVENT 活动 */
    private String catalogType;

    /** 时段与生效日期所用时区 */
    private String timezone;

    /** 生效起始日；空表示立即 */
    private LocalDate validFrom;

    /** 生效结束日；空表示长期 */
    private LocalDate validTo;

    /** 已发布版的生效时刻（UTC） */
    private LocalDateTime effectiveAt;

    /** 同时生效时的优先级，数大者优先 */
    private Integer priority;

    /** 互斥组；同组目录同一时刻只生效优先级最高的一份 */
    private String exclusiveGroup;

    /** 适用的下单来源（JSON 数组，如扫码点单、收银台、外卖平台）；空表示全部 */
    private String orderSources;

    /** 适用的履约方式（JSON 数组，如堂食、自提、外送）；空表示全部 */
    private String fulfillments;

    /** 启停：ENABLED 启用 / DISABLED 停用 */
    private String status;

    /** 冻结内容（结账对账用）：发布时的原文，快照摘要按它算 */
    private String frozenContent;

    /** 快照摘要 */
    private String snapshotHash;
}
