package ai.neargo.shop.product.api.biz;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.List;
import java.util.Map;

/**
 * B 端编辑商品：保存、提交审核、草稿发布预览 / 发布 / 放弃、修订历史。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizGoodsEditController {

    private final ai.neargo.shop.product.service.GoodsRevisionService revisionService;
    private final ai.neargo.shop.product.service.MerchantGoodsEditService goodsEdit;

    public BizGoodsEditController(ai.neargo.shop.product.service.GoodsRevisionService revisionService,
                                 ai.neargo.shop.product.service.MerchantGoodsEditService goodsEdit) {
        this.revisionService = revisionService;
        this.goodsEdit = goodsEdit;
    }

    /**
     * 新建 / 编辑。<b>保存后回到待审核并强制下架</b> —— 否则「改成别的东西再卖」能绕开审核。
     *
     * <p><b>请求体里没有 {@code type}</b>：五品类由 {@code categoryNo} 带出来
     * （见 {@code CategoryService#categoryTypeOf}）。老客户端还在发的那个值
     * 由 Jackson 当未知字段忽略，不会 400。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/save")
    public GoodsVO save(@RequestBody SaveGoodsReq req) {
        return goodsEdit.save(BizContext.requireMerchantNo(), new MerchantGoodsService.SaveCommand(
                req.goodsNo(), req.title(), req.subtitle(),
                req.titleI18n(), req.subtitleI18n(), req.categoryNo(),
                req.cover(), req.images(),
                req.specGroups() == null ? List.of() : req.specGroups().stream()
                        .map(g -> new MerchantGoodsService.SpecGroup(
                                g.name(), g.options(), g.optionCodes(), g.templateNo()))
                        .toList(),
                req.skus() == null ? List.of() : req.skus().stream()
                        .map(s -> new MerchantGoodsService.Sku(
                                s.skuNo(), s.optionValues(), s.price(), s.priceByMarket(), s.stock(),
                                s.originPrice(), s.nominalGram(), s.costPrice(),
                                s.barcode(), s.merchantSkuCode(), s.saleUnit()))
                        .toList(),
                req.fulfillments(),
                req.limitPerUser(),
                req.fresh() == null ? null : new MerchantGoodsService.FreshSpec(
                        req.fresh().cutoffAt(), req.fresh().arrivalDesc(),
                        req.fresh().weighed(), req.fresh().origin()),
                req.service() == null ? null : new MerchantGoodsService.ServiceSpec(
                        req.service().durationMin(), req.service().storeName()),
                req.groupBuy() == null ? null : new MerchantGoodsService.GroupBuySpec(
                        req.groupBuy().minCount(), req.groupBuy().price()),
                req.stdNo(), req.detail(), req.detailImages(),
                req.params() == null ? null : req.params().stream()
                        .map(x -> new MerchantGoodsService.GoodsParam(
                                x.dimNo(), x.name(), x.valueNo(), x.code(), x.label()))
                        .toList(),
                req.saleMode(), req.restrictedRegions(), req.entrySource(), req.freightTemplateNo()));
    }

    /**
     * 提交审核：草稿 → 待审（批 D）。
     *
     * <p>此前是「保存即提审」，商家填一半点保存就进了运营的待审队列。
     * 重复点击无副作用 —— 已在审的再点一次不该报错。
     */
    /**
     * 发布草稿（双版本）。审核关：原子换版，买家看到的从整份旧版直接变整份新版；
     * 审核开：提交待审，**线上继续卖旧版**。80018=草稿基版过期（先看差异再重提）。
     */
    /**
     * 发布预览：草稿 dry-run 烘焙后与线上的字段级差异。diff 在服务端算 ——
     * 端上比原始 payload 会漏「文案将随规格库刷新」，而那正是发布前最该看见的。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/goods/{goodsNo}/publish-preview")
    public ai.neargo.shop.product.dto.PublishPreviewVO publishPreview(@PathVariable String goodsNo) {
        return goodsEdit.publishPreview(BizContext.requireMerchantNo(), goodsNo);
    }

    /**
     * 提交历史：这件货的每一版 —— 何时存、谁存、怎么录的、改了哪几项、何时发布、谁发的。
     *
     * <p>发布预览回的是「当前草稿 vs 此刻线上」<b>一份</b>差异，发布完草稿行就被物理删掉。
     * 于是此前发完只剩线上那一份，查不到「发过什么」—— 连发布冲突时
     * 「线上在你保存之后变过」也说不出是谁改的。这个端点补的就是那条轴。
     *
     * <p>不分页：一件商品的版本数以十计，而「线上在售那一版不一定是最新那一版」
     * 要一眼找得到 —— 分页会把它翻到第二页去。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/goods/{goodsNo}/revisions")
    public List<ai.neargo.shop.product.dto.GoodsRevisionVO> revisions(@PathVariable String goodsNo) {
        return revisionService.list(BizContext.requireMerchantNo(), goodsNo);
    }

    /**
     * 某一版的详情：两份差异（对比它的基版 / 对比此刻线上）。
     *
     * <p>两份回答两个不同的问题：「这一版当年干了什么」用于追溯，
     * 「它跟现在差多少」用于决定要不要取回。只给一份的话，
     * 商家没法判断取回会动到哪些东西。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/goods/{goodsNo}/revisions/{revisionNo}")
    public ai.neargo.shop.product.dto.GoodsRevisionVO revision(@PathVariable String goodsNo,
                                                               @PathVariable int revisionNo) {
        return revisionService.detail(BizContext.requireMerchantNo(), goodsNo, revisionNo);
    }

    /**
     * 以某一版建草稿。**不直接改线上** —— 回滚也是一次发布，要走同一道差异确认。
     * 这里只把那一版的快照写成一份新的未发布版本，发布那一步照旧。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/revisions/{revisionNo}/fork")
    public ai.neargo.shop.product.dto.GoodsRevisionVO forkRevision(@PathVariable String goodsNo,
                                                                   @PathVariable int revisionNo) {
        return revisionService.fork(BizContext.requireMerchantNo(), goodsNo, revisionNo);
    }

    /**
     * {@code confirmVersion}（可选）：冲突（80018）后的出路。取自 publish-preview
     * 下发的 {@code baseVersion} —— 商家看过以此刻线上为基准的差异后显式确认，
     * 端上原样带回。不带 = 正常发布，基版过期就拒。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/publish")
    public GoodsVO publishDraft(@PathVariable String goodsNo,
                                @RequestBody(required = false) PublishReq req) {
        return goodsEdit.publishDraft(BizContext.requireMerchantNo(), goodsNo,
                req == null ? null : req.confirmVersion());
    }

    public record PublishReq(Long confirmVersion) {
    }

    /**
     * 放弃草稿 —— 冲突后的另一条出路（「以线上最新版为准重新编辑」），
     * 也是商家存了一版不想要的修改时的正常退路。幂等；线上一个字节不动。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/draft/discard")
    public GoodsVO discardDraft(@PathVariable String goodsNo) {
        return goodsEdit.discardDraft(BizContext.requireMerchantNo(), goodsNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/submit")
    public GoodsVO submit(@PathVariable String goodsNo) {
        return goodsEdit.submitForAudit(BizContext.requireMerchantNo(), goodsNo);
    }

    /**
     * <b>没有 {@code type} 字段</b>：五品类由 {@code categoryNo} 派生（P1-1）。
     *
     * <p>留一个「收下但忽略」的字段看着更兼容，其实更糟：契约对齐守卫
     * （{@code wire-alignment.test.ts}）会因为「后端收、前端不发」一直红，
     * 而下一个人读到它会以为这个值还起作用。老客户端仍在发的那个 {@code type}
     * 由 Jackson 按未知字段忽略掉（本仓库没开 FAIL_ON_UNKNOWN_PROPERTIES），
     * 不会 400。
     */
    public record SaveGoodsReq(String goodsNo, String title, String subtitle,
                               Map<String, String> titleI18n, Map<String, String> subtitleI18n,
                               String categoryNo, String cover, List<String> images,
                               List<SpecGroupReq> specGroups, List<SkuReq> skus,
                               List<String> fulfillments,
                               Integer limitPerUser, FreshReq fresh, ServiceReq service,
                               GroupBuyReq groupBuy,
                               /**
                                * 引用的标准品；不传 = 自建品。
                                *
                                * <p>传了它，服务端会用标准品的 {@code categoryNo} 与
                                * {@code optionCode} <b>覆盖</b>请求里的值 —— 端上只是「填充」，
                                * 而填充过的表单商家能随便改。
                                */
                               String stdNo,
                               /** 图文详情正文（纯文本）。不传 = 不改，传空串 = 清空 */
                               String detail,
                               /** 详情区长图。不传 = 不改，传空数组 = 清空 */
                               List<String> detailImages,
                               /** 商品参数（产地/保质期/材质…）。不传 = 不改，传空数组 = 清空 */
                               List<GoodsParamReq> params,
                               /** 销售方式：NORMAL 正常售卖 / ACTIVITY_ONLY 仅活动。不传 = 不改 */
                               String saleMode,
                               /**
                                * 限购地区（#3）：不卖到的省级 regionCode 列表。不传 = 不改，传空数组 = 清空（全国）。
                                */
                               List<String> restrictedRegions,
                               /**
                                * 这一版怎么录的：MANUAL / QUICK_TEXT / ZIP / IMAGE。不传 = MANUAL。
                                * 只进提交历史，不影响任何业务判断。
                                */
                               String entrySource,
                               /**
                                * 运费模板（V385，ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店。
                                */
                               String freightTemplateNo) {
    }

    /** 一条商品参数。量纲型（功率、净重）平台不枚举值，那时只有 label */
    /**
     * @param name 维度名（「产地」）。**端上原样带上来当快照存** ——
     *             与 specGroups 里的组名同一口径：商家事后改本店叫法，
     *             已经建好的商品不该跟着变。
     */
    public record GoodsParamReq(String dimNo, String name, String valueNo, String code, String label) {
    }

    /** 生鲜段。留空 = 不改；只在品类是 FRESH 时写入 */
    public record FreshReq(Long cutoffAt, String arrivalDesc, Boolean weighed, String origin) {
    }

    /** 服务段。留空 = 不改；只在品类是 SERVICE 时写入 */
    public record ServiceReq(Integer durationMin, String storeName) {
    }

    /** 拼团档。两个值要么都给要么都不给 —— 缺一个开不出团，而界面上看着是配着的 */
    public record GroupBuyReq(Integer minCount, Long price) {
    }

    public record SpecGroupReq(String name, List<String> options, List<String> optionCodes,
                               String templateNo) {
    }

    /** @param originPrice 划线价；@param nominalGram 标称重量（克）。两者都是「留空 = 不改」 */
    public record SkuReq(String skuNo, List<String> optionValues, long price,
                         Map<String, Long> priceByMarket, int stock,
                         Long originPrice, Integer nominalGram,
                         /** 成本价（最小货币单位）。不传 = 不改，&lt;= 0 = 清空 */
                         Long costPrice,
                         /**
                          * 商品条码 EAN-13 / UPC。<b>不传 = 不改，传空串 = 清空</b>。
                          * 与 ERP、收银秤、供应商发货单的通用键 —— 平台生成的 skuNo 它们都不认识。
                          */
                         String barcode,
                         /** 商家自有货号。他 ERP 里的主键，在他自己的命名空间里唯一 */
                         String merchantSkuCode,
                         /** 计量单位（件/斤/kg/份）。称重品与计件品的分界 */
                         String saleUnit) {
    }
}
