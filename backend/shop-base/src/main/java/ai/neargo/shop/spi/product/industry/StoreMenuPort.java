package ai.neargo.shop.spi.product.industry;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/**
 * 行业的门店餐牌（存在 prd_store_catalog 及其分类、条目、时段）。读写的都是可编辑的草稿；
 * 发布出去的内容由 {@link #release} 另存一份，之后不再改。写方法必须在商品库事务里调用。
 */
public interface StoreMenuPort {
    String DRAFT = "DRAFT";
    String PUBLISHED = "PUBLISHED";
    String DISABLED = "DISABLED";

    /**
     * status 是 DRAFT（有未发布的改动）、PUBLISHED（与已发布的一致）、DISABLED 之一；
     * extension 是行业自己的 JSON，商品模块不解释。
     */
    record Head(String entityNo, String storeNo, String menuNo, String name, String menuType, String timezone,
            LocalDate validFrom, LocalDate validTo, Integer priority, String exclusiveGroup, String status,
            List<String> orderSources, List<String> fulfillments, String extension, long version) { }

    record HeadPage(List<Head> rows, long total) { }

    record Category(String categoryNo, String name, Integer sortNo, List<Item> items) { }

    record Item(String itemNo, String goodsNo, Integer sortNo, boolean enabled, String skuScope, String optionMode,
            List<String> optionGroupNos, List<Sku> skus) { }

    /** price 空表示用商品价；selected=false 的行只带价，不表示勾选。 */
    record Sku(String skuNo, boolean selected, Long price, String recipeNo) { }

    /** 每周时段填 weekday，例外日填 localDate 与 mode。 */
    record Rule(String ruleNo, Integer weekday, LocalDate localDate, String mode, LocalTime startTime,
            LocalTime endTime, Integer endDayOffset) { }

    record Release(String releaseNo, long sequence, LocalDateTime effectiveAt, String content, String contentHash) { }

    Head menu(String entityNo, String storeNo, String menuNo, boolean lock);

    /** status、keyword 可空；按菜单号升序。 */
    HeadPage page(String entityNo, String storeNo, String status, String keyword, int page, int size);

    /** 未停用的餐牌，按菜单号升序。 */
    List<String> activeMenuNos(String entityNo, String storeNo);

    void insert(Head head);

    /** 版本不符返回 false；成功后版本加一。 */
    boolean update(Head head, String actor);

    List<Category> categories(String entityNo, String menuNo);

    void replaceCategories(String entityNo, String storeNo, String menuNo, List<Category> categories);

    List<Rule> rules(String entityNo, String menuNo);

    void replaceRules(String entityNo, String menuNo, List<Rule> rules);

    /** 存下已发布的一版；原来的一版降为上一版，再早的删除。 */
    void release(Head head, Release release);
}
