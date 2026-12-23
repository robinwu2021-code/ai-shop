package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 商品：标题、图文、类目、履约方式；带一段行业扩展内容
 *
 * <p>表 {@code prd_goods}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_goods")
public class PrdGoods extends BaseEntity {

    /** 商品编号（菜品、服务项目也是商品） */
    private String goodsNo;

    /** 所属经营主体 */
    private String entityNo;

    /** 所属门店；为空表示主体下各店共用 */
    private String storeNo;

    /** 门店名快照，用于列表展示 */
    private String storeName;

    /** 引用的标准品编号；空表示自建品 */
    private String stdNo;

    /** 商品标题（中文权威） */
    private String title;

    /** 标题多语言（JSON，如 en、ar）；缺的语言回落中文标题 */
    private String titleI18n;

    /** 副标题 */
    private String subtitle;

    /** 副标题多语言（JSON） */
    private String subtitleI18n;

    /** 封面图地址 */
    private String cover;

    /** 轮播图地址（JSON 数组） */
    private String images;

    /** 图文详情正文（纯文本） */
    private String detail;

    /** 详情区长图（JSON 数组，按顺序全宽竖排） */
    private String detailImages;

    /** 商品形态：NORMAL 普通 / FRESH 生鲜 / SERVICE 服务 / VIRTUAL 虚拟 / CARD 卡 */
    private String type;

    /** 行业：RETAIL 零售 / FNB 餐饮 / BEAUTY 美业；决定行业扩展内容的结构 */
    private String industryCode;

    /** 行业扩展内容：餐饮放菜品类型（SINGLE 单品 / BUNDLE 套餐 / ADDON 加料）、建议制作秒数、别名与过敏标签展示、称重计量允差；美业放服务时长、前后缓冲、步骤模板与注意事项 */
    private String industryExt;

    /** 平台类目编号 */
    private String categoryNo;

    /** 支持的履约方式（JSON 数组，如自提、配送、到店、堂食） */
    private String fulfillments;

    /** 商品选用的规格维度与取值（JSON），SKU 由它生成 */
    private String specGroups;

    /** 商品参数（JSON），不分 SKU，只用于展示与筛选 */
    private String params;

    /** 评分 */
    private Integer rating;

    /** 评价数 */
    private Integer ratingCount;

    /** 累计销量 */
    private Integer sales;

    /** 每人限购件数；空或 0 不限 */
    private Integer limitPerUser;

    /** 主体级是否上架：1 上架 / 0 下架；门店级以门店目录为准 */
    private Integer onSale;

    /** 重审期间记住的上架意向，过审时据此恢复上架，用完清零 */
    private Integer pendingOnSale;

    /** 销售方式：NORMAL 正常售卖 / ACTIVITY_ONLY 仅在活动中售卖 */
    private String saleMode;

    /** 审核结果：DRAFT 草稿（不进待审）/ AUDITING 待审 / APPROVED 已过审 / REJECTED 已驳回 */
    private String auditStatus;

    /** 最近一次驳回或强制下架的原因，过审时清空 */
    private String auditReason;

    /** 是否被平台压下（强制下架或平台下架）：1 是；过审或商家重新上架时清零 */
    private Integer platformSuspended;

    /** 最近一次送审的审核单号（审核过程在审核服务） */
    private String reviewNo;

    /** 当前线上生效的商品修订号 */
    private Integer onlineRevisionNo;

    /** 截单时间（毫秒） */
    private Long cutoffAt;

    /** 到货说明文案 */
    private String arrivalDesc;

    /** 是否称重商品：1 称重 / 0 计件 */
    private Integer weighed;

    /** 产地 */
    private String origin;

    /** 服务时长（分钟），服务类商品用（只由服务定义发布镜像写入，整行更新不回写） */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer durationMin;

    /** 本商品发放的积分数；空则按成交额兜底比例，赠品行不发 */
    private Integer pointsConfig;

    /** 团购价（最小货币单位）；空表示未开放拼团 */
    private Long groupPriceMinor;

    /** 起团人数；未配时按 2 人起 */
    private Integer groupMinCount;

    /** 端级可售例外（JSON，如 iOS 不可售）；空则按渠道类目规则 */
    private String sellableOverride;

    /** 商品允许的支付方式（JSON 数组：ONLINE 线上 / OFFLINE 线下） */
    private String payModes;

    /** 记不记库存：INHERIT 跟随分类 / ON 记 / OFF 不记 */
    private String invMode;

    /** 新品开售提醒已发送时间（毫秒）；空表示还没发 */
    private Long newNotifiedAt;

    /** 不卖到的省级地区码（JSON 数组）；空表示全国可售 */
    private String restrictedRegions;

    /** 商品指定的运费模板号；空表示跟随门店 */
    private String freightTemplateNo;

    /** 来自哪件总部商品；空 = 本店自建 */
    private String sourceGoodsNo;

    /** 套用的总部商品修订号 */
    private Integer sourceRevisionNo;

    /** 来自哪次总部下发（mch_hq_release） */
    private String sourceReleaseNo;

    /** 总部商品上：下发后门店能否改价，1 能 / 0 不能 */
    private Integer storePriceEditable;
}
