package ai.neargo.shop.spi.product.industry;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 套餐的草稿：头、分组与可选项（TDD-餐饮F1商品并入prd §8）。头落在规格表上，用归属标记与零售规格库分开。
 *
 * <p>写方法和带锁的读必须在调用方已开的商品事务里；归属由每次传入的主体核对。套餐能不能嵌套、状态怎么走由调用方定。
 */
public interface BundlePort {
    /** {@code version} 是乐观锁，发布也会加一；{@code configVersion} 只在改定义时加一。 */
    record Head(String entityNo, String skuNo, long configVersion, String status, String publishedRevisionNo,
            long version) { }

    record Group(String groupNo, String name, BigDecimal minQty, BigDecimal maxQty, String baseSkuNo, int sortNo) { }

    record Choice(String choiceNo, String groupNo, String skuNo, BigDecimal unitsPerPick, String priceMode,
            BigDecimal defaultQty, BigDecimal minQty, BigDecimal maxQty, int sortNo) { }

    record Definition(List<Group> groups, List<Choice> choices) { }

    record HeadPage(List<Head> rows, long total) { }

    /** 没有时返回 null。 */
    Head head(String entityNo, String skuNo, boolean lock);

    /** 这些 SKU 里哪些自己就是套餐，按 SKU 升序。 */
    List<Head> heads(String entityNo, Collection<String> skuNos, boolean lock);

    /** 按 SKU 升序翻页。 */
    HeadPage page(String entityNo, int page, int size);

    /** SKU 已经建过套餐时抛唯一键冲突。 */
    void insertHead(Head head);

    /** 按 {@code head.version()} 更新，成功后版本加一；版本不对返回 false。 */
    boolean updateHead(Head head);

    /** 分组按排序号、编号升序；可选项按组编号、排序号、编号升序。 */
    Definition definition(String entityNo, String skuNo);

    /** 整个定义替换。组或可选项的编号被别的套餐占用时抛唯一键冲突。 */
    void replaceDefinition(String entityNo, String skuNo, Definition definition);

    /** 这个 SKU 是不是已经被某个套餐当成员或差价基准；带锁读。 */
    boolean usedAsMember(String entityNo, String skuNo);
}
