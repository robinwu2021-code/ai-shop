package ai.neargo.shop.spi.product.industry;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 加料的草稿：单项加料、组合加料与组合明细（TDD-餐饮F1商品并入prd §8）。落在规格表上，用归属标记与零售规格库分开。
 *
 * <p>写方法和带锁的读必须在调用方已开的商品事务里；编号由调用方签发，归属由每次传入的主体核对。
 */
public interface ModifierPort {
    /** {@code salesSkuNo}、{@code inventoryMode}、{@code publishedRevisionNo} 可以为空；{@code version} 是乐观锁。 */
    record Modifier(String entityNo, String modifierNo, String name, String kind, String salesSkuNo,
            String inventoryMode, String status, String publishedRevisionNo, long version) { }

    /** 组合里的一个成员，{@code quantity} 最多三位小数。 */
    record Member(String comboNo, String componentNo, String memberNo, BigDecimal quantity) { }

    record ModifierPage(List<Modifier> rows, long total) { }

    /** 没有时返回 null。 */
    Modifier modifier(String entityNo, String modifierNo, boolean lock);

    /** 按加料编号升序翻页。 */
    ModifierPage page(String entityNo, int page, int size);

    void insert(Modifier modifier);

    /** 按 {@code modifier.version()} 更新，成功后版本加一；版本不对返回 false。 */
    boolean update(Modifier modifier);

    /** 按成员编号升序。 */
    List<Member> members(String entityNo, Collection<String> comboNos);

    /** 整组替换。 */
    void replaceMembers(String entityNo, String comboNo, List<Member> members);
}
