package ai.neargo.shop.product.service;

import java.util.List;
import java.util.Map;

/**
 * 商家商品的命令与简要结构（保存命令、SKU、规格组等记录类型）。
 *
 * <p>商品读写已按能力拆到各服务（重构方案 S1）：列表 / 详情 {@code MerchantGoodsListService} /
 * {@code MerchantGoodsQueryService}，编辑 {@code MerchantGoodsEditService}，上下架 {@code MerchantGoodsToggleService}，
 * 门店价与库存 {@code MerchantGoodsStoreService}，运营 {@code OpsGoodsQueryService} / {@code OpsGoodsAuditService} /
 * {@code OpsGoodsGovernService}。这里只剩它们共用的记录类型：它们也是修订快照（{@code prd_goods_revision.payload}）
 * 与 B 端保存接口的形状，改名或拆分要连同快照兼容一起做，单独排期。
 */
public interface MerchantGoodsService {

    record GoodsBrief(String goodsNo, String title) {
    }

    /**
     * @param limitPerUser 每人限购，0 = 不限。<b>留空 = 不改</b>
     * @param fresh        生鲜段。<b>留空 = 不改</b>；只在派生出的品类是 FRESH 时写入
     * @param service      服务段。同上，只在 SERVICE 时写入
     * @param groupBuy     拼团档。<b>两个值必须一起给</b>（缺一个开不出团），留空 = 不改
     * @param stdNo        引用的平台标准品；留空 = 自建品。<b>传了它，类目与 optionCode
     *                     以标准品为准</b>（服务端覆盖请求值）—— code 能被改掉的话跨店可比就没了
     */
    record SaveCommand(String goodsNo, String title, String subtitle,
                       Map<String, String> titleI18n, Map<String, String> subtitleI18n,
                       String categoryNo, String cover, List<String> images,
                       List<SpecGroup> specGroups, List<Sku> skus,
                       List<String> fulfillments,
                       Integer limitPerUser, FreshSpec fresh, ServiceSpec service,
                       GroupBuySpec groupBuy,
                       String stdNo,
                       /**
                        * 图文详情正文（纯文本）。<b>不传 = 不改</b>，与其余可选字段同一口径；
                        * 传空串 = 清空。
                        */
                       String detail,
                       /**
                        * 图文详情区的长图（与顶部轮播 {@code images} 分开）。
                        * <b>不传 = 不改</b>，传空数组 = 清空。
                        */
                       List<String> detailImages,
                       /**
                        * 商品参数（V250）：产地 / 保质期 / 材质这一类，<b>不分 SKU</b>。
                        * <b>不传 = 不改</b>，传空数组 = 清空 —— 与 detailImages 同一口径。
                        */
                       List<GoodsParam> params,
                       /**
                        * 销售方式（V340）：NORMAL / ACTIVITY_ONLY。<b>不传 = 不改</b>（新建默认 NORMAL）。
                        * 在售商品改它与改价同一套：存草稿、发布后生效 —— 草稿存的就是这整份指令。
                        */
                       String saleMode,
                       /**
                        * 限购地区（#3）：这件货<b>不卖到</b>哪些省，省级 regionCode 列表（如 {@code ["65","54"]}）。
                        * 排除语义:默认全国可售、列表内不可售。<b>不传 = 不改，传空数组 = 清空（恢复全国）</b>。
                        */
                       List<String> restrictedRegions,
                       /**
                        * 这一版<b>怎么录的</b>：MANUAL 手填 / QUICK_TEXT 快速录入 /
                        * ZIP 压缩包 / IMAGE 图片识别。<b>不传 = MANUAL</b>。
                        *
                        * <p>只进提交历史，不影响任何业务判断 —— 它是识别与历史的接缝：
                        * 三个月后问「这批参数哪来的」，答案在这一列。
                        */
                       String entrySource,
                       /**
                        * 商品指定的运费模板（V385，ADR-031）。不传 = 不改；空串 = 清掉、跟随门店。
                        * 只能是平台在用的模板。物流设置不进草稿、不送审：保存即生效。
                        */
                       String freightTemplateNo) {

        /** 不带运费模板的签名：存量调用方（不改运费模板） */
        public SaveCommand(String goodsNo, String title, String subtitle,
                           Map<String, String> titleI18n, Map<String, String> subtitleI18n,
                           String categoryNo, String cover, List<String> images,
                           List<SpecGroup> specGroups, List<Sku> skus,
                           List<String> fulfillments,
                           Integer limitPerUser, FreshSpec fresh, ServiceSpec service,
                           GroupBuySpec groupBuy,
                           String stdNo,
                           String detail,
                           List<String> detailImages,
                           List<GoodsParam> params,
                           String saleMode,
                           List<String> restrictedRegions,
                           String entrySource) {
            this(goodsNo, title, subtitle, titleI18n, subtitleI18n, categoryNo, cover, images, specGroups, skus,
                    fulfillments, limitPerUser, fresh, service, groupBuy, stdNo, detail, detailImages, params,
                    saleMode, restrictedRegions, entrySource, null);
        }
    }

    /**
     * 一条商品参数。
     *
     * <p>{@code valueNo} 是平台值池里的编号，**有它才参与筛选与跨店比较**；
     * 量纲型（功率、净重）平台不枚举值，那时只有 {@code label}。
     */
    record GoodsParam(String dimNo, String name, String valueNo, String code, String label) {
    }

    /**
     * 生鲜专有属性。<b>此前这几列只有 DevSeeder 写得进去</b> ——
     * {@code PrdGoods} 的类注释写着「差异字段按 type 各用各的」，而商家一个都填不了：
     * 建出来的生鲜没有截单时间、没有产地、不按重结算，
     * 于是「按标称预扣、称重后多退少补」这条链在真实数据上根本跑不起来。
     *
     * @param cutoffAt    当天几点前下单（毫秒时间戳）。与「到点」是两件事，见词典 §12
     * @param arrivalDesc 预计到货描述，如「次日 17:00 前到点」
     * @param weighed     是否按实称多退少补
     * @param origin      产地
     */
    record FreshSpec(Long cutoffAt, String arrivalDesc, Boolean weighed, String origin) {
    }

    /**
     * 服务专有属性。
     *
     * @param durationMin 服务时长（分钟）
     * @param storeName   可核销门店名
     */
    record ServiceSpec(Integer durationMin, String storeName) {
    }

    /**
     * 拼团档。<b>价格存在商品上而不是让开团人填</b>：开团的是用户，定价的必须是商家。
     *
     * <p>配齐两个值才算「能开团」，缺一个都开不出来（{@code GoodsServiceImpl.groupBuyConf}）——
     * 所以这里也要么两个都给，要么都不给。此前这两列没有任何写入路径，
     * 「可开团的商品」那一栏因此**恒为空**。
     *
     * @param minCount   起团人数；一个人不叫团，最小 2
     * @param priceMinor 团购价（最小货币单位）
     */
    record GroupBuySpec(Integer minCount, Long priceMinor) {
    }

    record SpecGroup(String name, List<String> options, List<String> optionCodes,
                     String templateNo) {
    }

    /**
     * @param barcode          商品条码 EAN-13 / UPC。**留空 = 不改**，与其余可选字段同口径
     * @param merchantSkuCode  商家自有货号（他 ERP 里的主键）
     * @param saleUnit         计量单位（件/斤/kg/份）
     *
     * <p>这三列是 ERP 对接的前提：平台生成的 {@code skuNo} 外部系统一个都不认识。
     */
    record Sku(String skuNo, List<String> optionValues, long price,
               Map<String, Long> priceByMarket, int stock,
               Long originPrice, Integer nominalGram, Long costPrice,
               String barcode, String merchantSkuCode, String saleUnit) {
    }

    record SpecOption(String code, String label) {
    }
}
