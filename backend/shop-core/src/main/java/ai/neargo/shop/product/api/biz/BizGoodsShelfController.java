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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.List;

/**
 * B 端商品经营：上下架、付款方式、库存与门店库存、预售截单、门店价、关某路履约前的影响清单。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizGoodsShelfController {

    private final ai.neargo.shop.product.service.MerchantGoodsSettingsService goodsSettings;
    private final ai.neargo.shop.product.service.MerchantShelfQueryService shelfQuery;
    private final ai.neargo.shop.product.service.MerchantGoodsStoreService goodsStore;
    private final ai.neargo.shop.product.service.MerchantGoodsToggleService goodsToggle;

    public BizGoodsShelfController(ai.neargo.shop.product.service.MerchantGoodsSettingsService goodsSettings,
                                  ai.neargo.shop.product.service.MerchantShelfQueryService shelfQuery,
                                  ai.neargo.shop.product.service.MerchantGoodsStoreService goodsStore,
                                  ai.neargo.shop.product.service.MerchantGoodsToggleService goodsToggle) {
        this.goodsSettings = goodsSettings;
        this.shelfQuery = shelfQuery;
        this.goodsStore = goodsStore;
        this.goodsToggle = goodsToggle;
    }

    /**
     * 关掉某一路送货方式会影响的在售商品（P1）：本店货架上只勾了这一路的。
     * 端上关路前的确认框用它列清单 —— 商品不会被自动改动，所以要让商家看见名字。
     */
    @org.springframework.security.access.prepost.PreAuthorize("@perm.canBiz('" + ai.neargo.shop.auth.BizPerms.STORE + "')")
    @org.springframework.web.bind.annotation.GetMapping("/biz/stores/{storeNo}/fulfillment/{channel}/impact")
    public java.util.List<MerchantGoodsService.GoodsBrief> fulfillmentImpact(
            @org.springframework.web.bind.annotation.PathVariable String storeNo,
            @org.springframework.web.bind.annotation.PathVariable String channel) {
        return shelfQuery.onlyFulfillment(ai.neargo.shop.auth.BizContext.requireMerchantNo(),
                "default".equals(storeNo) ? null : storeNo, channel);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/toggle")
    public GoodsVO toggle(@PathVariable String goodsNo, @RequestBody @jakarta.validation.Valid ToggleReq req) {
        return goodsToggle.toggle(BizContext.requireMerchantNo(), goodsNo, req.onSale());
    }

    /** 这件货支持哪几种付款（线上恒在）。PRD-支付方式 AC-1 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/goods/{goodsNo}/pay-mode")
    public PayModeResp payMode(@PathVariable String goodsNo) {
        return new PayModeResp(goodsNo, goodsSettings.payModes(BizContext.requireMerchantNo(), goodsNo));
    }

    /**
     * 改支付方式。<b>不触发重审、不进草稿</b> —— 与上下架同类的经营开关。
     * 买家最终能不能选线下，还要过类目、主体资质、门店开关三层（{@code PayModeServiceImpl}）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PutMapping("/biz/goods/{goodsNo}/pay-mode")
    public PayModeResp setPayMode(@PathVariable String goodsNo, @RequestBody PayModeReq req) {
        return new PayModeResp(goodsNo,
                goodsSettings.setPayModes(BizContext.requireMerchantNo(), goodsNo, req.payModes()));
    }

    public record PayModeReq(List<String> payModes) {
    }

    public record PayModeResp(String goodsNo, List<String> payModes) {
    }

    /** 改库存。<b>不触发重审</b> —— 补货是每天都在做的事。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/goods/{goodsNo}/stock")
    public GoodsVO stock(@PathVariable String goodsNo, @RequestBody @jakarta.validation.Valid StockReq req) {
        return goodsStore.saveStock(BizContext.requireMerchantNo(), goodsNo,
                req.skuNo(), req.stock());
    }

    /**
     * 设置**当前门店**的库存（多门店）。门店取请求头 {@code X-Store-No}，不传用默认店。
     *
     * <p>⚠️ 第一次对某个 SKU 调用它，就把这个 SKU 整体切换成「按店管理」——
     * 此后没设过库存的门店卖不出这件商品。界面上要把这句话说清楚。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/goods/{goodsNo}/store-stock")
    public GoodsVO storeStock(@PathVariable String goodsNo, @RequestBody @jakarta.validation.Valid StockReq req) {
        var ctx = BizContext.current();
        return goodsStore.saveStoreStock(ctx.requireMerchantNo(), ctx.currentStoreNo(), goodsNo,
                req.skuNo(), req.stock());
    }

    /**
     * 只改截单与到货说明（生鲜）。<b>不触发重审、不下架</b> ——
     * 生鲜商家每天晚上定明天的截单，走 {@code /save} 的话改一次等于停一天生意。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/presale")
    public GoodsVO presale(@PathVariable String goodsNo, @RequestBody PresaleReq req) {
        return goodsSettings.savePresaleCutoff(BizContext.requireMerchantNo(), goodsNo,
                req.cutoffAt(), req.arrivalDesc());
    }

    /** @param cutoffAt 当天几点前下单（毫秒时间戳）。与「到点」是两件事，见词典 §12 */
    public record PresaleReq(Long cutoffAt, String arrivalDesc) {
    }

    /**
     * 设置**当前门店**的售价（多门店）。门店取 {@code X-Store-No}，不传用默认店。
     *
     * <p>与 {@code store-stock} 同形状，但**回退方向相反**：没设过价的门店按主体价卖，
     * 而没设过库存的门店按 0 卖。挂 {@code biz:goods} 而不是 {@code biz:stock} ——
     * 改价是定价权，与补货不是一回事。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/{goodsNo}/store-price")
    public GoodsVO storePrice(@PathVariable String goodsNo, @RequestBody @jakarta.validation.Valid StorePriceReq req) {
        var ctx = BizContext.current();
        return goodsStore.saveStorePrice(ctx.requireMerchantNo(), ctx.currentStoreNo(), goodsNo,
                req.skuNo(), req.price(), req.originPrice());
    }

    /** @param price 空 = 取消本店单独定价，回到主体价（合法操作，不是漏填） */
    public record StorePriceReq(String skuNo, @jakarta.validation.constraints.PositiveOrZero Long price,
                                @jakarta.validation.constraints.PositiveOrZero Long originPrice) {
    }

    public record ToggleReq(@jakarta.validation.constraints.NotNull Boolean onSale) {
    }

    public record StockReq(String skuNo,
                           @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Integer stock) {
    }
}
