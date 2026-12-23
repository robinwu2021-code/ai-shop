package ai.neargo.shop.spi.product.industry;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 选配维度、选项与商品挂选配（TDD-餐饮F1商品并入prd §2.2）。落在规格表上，用途是选配，不生成 SKU，零售规格库看不到。
 *
 * <p>写方法和带锁的读必须在调用方已开的商品事务里；编号由调用方签发，归属由每次传入的主体核对。
 */
public interface OptionSpecPort {
    /** {@code selectionRules} 是互斥、依赖约束的 JSON 原文；{@code version} 是乐观锁。 */
    record Group(String entityNo, String groupNo, String name, BigDecimal minQty, BigDecimal maxQty, String status,
            String selectionRules, String publishedRevisionNo, long version) { }

    /** 选项来自规格值或加料；{@code sourceNo} 是对应的编号。 */
    record Item(String groupNo, String itemNo, String sourceKind, String sourceNo, BigDecimal minQty,
            BigDecimal maxQty, BigDecimal defaultQty, int sortNo) {
        private static final String SPEC_VALUE = "SPEC_VALUE";

        public String specValueNo() {
            return SPEC_VALUE.equals(sourceKind) ? sourceNo : null;
        }

        public String modifierNo() {
            return SPEC_VALUE.equals(sourceKind) ? null : sourceNo;
        }
    }

    /** 一件商品挂一个选配组。 */
    record Link(String goodsNo, String groupNo, int sortNo) { }

    record GroupPage(List<Group> rows, long total) { }

    /** 没有时返回 null。 */
    Group group(String entityNo, String groupNo, boolean lock);

    List<Group> groups(String entityNo, Collection<String> groupNos);

    /** 按组编号升序翻页。 */
    GroupPage page(String entityNo, int page, int size);

    void insertGroup(Group group);

    /** 按 {@code group.version()} 更新，成功后版本加一；版本不对返回 false。 */
    boolean updateGroup(Group group);

    /** 按排序号、选项编号升序。 */
    List<Item> items(String entityNo, Collection<String> groupNos);

    /** 没有时返回 null。 */
    Item item(String entityNo, String itemNo, boolean lock);

    /** 整组替换。选项编号被别的组占用时抛唯一键冲突。 */
    void replaceItems(String entityNo, String groupNo, List<Item> items);

    /** 按排序号、组编号升序。 */
    List<Link> linksOfGoods(String entityNo, String goodsNo, boolean lock);

    /** 按商品编号升序。 */
    List<Link> linksOfGroup(String entityNo, String groupNo, boolean lock);

    void addLink(String entityNo, Link link);

    void removeLink(String entityNo, String groupNo, String goodsNo);
}
