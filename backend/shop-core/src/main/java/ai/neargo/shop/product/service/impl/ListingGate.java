package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.product.service.CategoryTreeService;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.user.AdmissionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreCategoryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 上架闸门（与旧 {@code MerchantGoodsServiceImpl#requireListable} 同口径）：
 * 闸一 类目资质 —— 准入、资质码、资质过期（闸开关 {@code category.gate.enforce} 关着时只记不拦）；
 * 闸二 门店经营类目 —— 上架的商品，类目必须在这家店的经营类目里；
 * 闸三 次卡 —— 次卡类商品的每个在用规格都要绑次卡定义，否则收了钱发不出卡。
 */
@Component
public class ListingGate {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ListingGate.class);

    private final CategoryService categories;
    private final CategoryTreeService trees;
    private final AdmissionPort admission;
    private final MerchantQueryPort merchants;
    private final StoreCategoryPort storeCategories;
    private final PlatformSwitchPort switches;
    private final GoodsSkuStock stock;
    private final TimesCardSalePort timesCards;

    public ListingGate(CategoryService categories, CategoryTreeService trees, AdmissionPort admission,
                       MerchantQueryPort merchants, StoreCategoryPort storeCategories, PlatformSwitchPort switches,
                       GoodsSkuStock stock, TimesCardSalePort timesCards) {
        this.categories = categories;
        this.trees = trees;
        this.admission = admission;
        this.merchants = merchants;
        this.storeCategories = storeCategories;
        this.switches = switches;
        this.stock = stock;
        this.timesCards = timesCards;
    }

    public void requireListable(String merchantNo, String storeNo, PrdGoods g) {
        boolean card = GoodsKinds.TYPE_CARD.equals(g.getType());
        requireListable(merchantNo, storeNo, g.getCategoryNo(), card, card
                ? stock.allMarketSkus(List.of(g.getGoodsNo())).stream()
                        .filter(s -> !GoodsKinds.SKU_DISABLED.equals(s.getStatus())).map(PrdSku::getSkuNo).distinct().toList()
                : List.of());
    }

    /** 换版之前按草稿判。草稿里新加的规格还没有规格号，次卡类商品要先下架、加好规格、设好次卡再上架 */
    public void requireListable(String merchantNo, String storeNo, String categoryNo, List<String> skuNos) {
        requireListable(merchantNo, storeNo, categoryNo,
                GoodsKinds.TYPE_CARD.equals(categories.categoryTypeOf(categoryNo)), skuNos);
    }

    private void requireListable(String merchantNo, String storeNo, String categoryNo, boolean card,
                                 List<String> skuNos) {
        requireCategoryAuthorized(merchantNo, categoryNo);
        requireInStore(merchantNo, storeNo, categoryNo);
        if (card) {
            timesCards.requireDefined(merchantNo, skuNos);
        }
    }

    /** 门店是否经营这个类目；门店没配经营类目视为都经营，没归类的商品不卡 */
    public boolean sellsHere(String storeNo, String categoryNo) {
        if (categoryNo == null || categoryNo.isBlank()) {
            return true;
        }
        List<String> cats = storeCategories.categoryNosOf(storeNo);
        return cats.isEmpty() || cats.contains(categoryNo);
    }

    private void requireCategoryAuthorized(String merchantNo, String categoryNo) {
        boolean categorized = categoryNo != null && !categoryNo.isBlank();
        String required = categorized ? categories.requiredCodeOf(categoryNo) : null;
        boolean needsQualification = required != null && !required.isBlank();
        admission.requireListingAllowed(merchantNo, categoryNo, needsQualification);
        if (!needsQualification) {
            return; // 没归类的不卡资质：归类是否必填是另一个决定
        }
        if (!merchants.authorizedCategoryCodes(merchantNo).contains(required)) {
            if (!enforced()) {
                log.warn("[类目闸] 放行未授权上架：merchant={} category={} 需要码={}（enforce=false）",
                        merchantNo, categoryNo, required);
                return;
            }
            throw BizException.of(ErrorCode.CATEGORY_NOT_AUTHORIZED);
        }
        // 过期与未授权一起开、一起关，否则会出现「没证的能上、证过期的不能上」
        if (merchants.hasExpiredQualification(merchantNo)) {
            if (!enforced()) {
                log.warn("[类目闸] 放行资质过期的上架：merchant={}（enforce=false）", merchantNo);
                return;
            }
            throw BizException.of(ErrorCode.QUALIFICATION_EXPIRED);
        }
    }

    /** 闸二单独用：保存时先判经营类目（在草稿分支之前），资质留到上架那一刻 */
    public void requireInStore(String merchantNo, String storeNo, String categoryNo) {
        if (storeNo == null || storeNo.isBlank() || categoryNo == null || categoryNo.isBlank()
                || !categories.isActive(categoryNo) || storeCategories.categoryNosOf(storeNo).contains(categoryNo)) {
            return;
        }
        // 报错点名哪家店能卖：一句「请先添加」或「去某某店上架」正是他要的出路
        List<String> siblings = DataScopeContext.executeWithoutScope(() -> merchants.storeNos(merchantNo).stream()
                .filter(s -> !s.equals(storeNo)).filter(s -> storeCategories.categoryNosOf(s).contains(categoryNo))
                .toList());
        List<String> wanted = new ArrayList<>(siblings);
        wanted.add(storeNo);
        Map<String, String> names = DataScopeContext.executeWithoutScope(() -> merchants.storeNames(wanted));
        String here = names.getOrDefault(storeNo, storeNo);
        String category = categoryName(categoryNo);
        if (siblings.isEmpty()) {
            throw BizException.of(ErrorCode.GOODS_CATEGORY_NOT_IN_STORE, here, category);
        }
        throw BizException.of(ErrorCode.GOODS_CATEGORY_IN_OTHER_STORE, here, category,
                siblings.stream().map(s -> names.getOrDefault(s, s)).collect(Collectors.joining("、")));
    }

    private String categoryName(String categoryNo) {
        for (var lv1 : trees.tree()) {
            if (categoryNo.equals(lv1.categoryNo())) {
                return lv1.name();
            }
            for (var lv2 : lv1.children()) {
                if (categoryNo.equals(lv2.categoryNo())) {
                    return lv2.name();
                }
            }
        }
        return categoryNo;
    }

    /** 关掉的只是「拦」不是「判」：判据照跑，命中时记 WARN，是开闸前估影响面的依据 */
    private boolean enforced() {
        return switches.bool("category.gate.enforce", false);
    }
}
