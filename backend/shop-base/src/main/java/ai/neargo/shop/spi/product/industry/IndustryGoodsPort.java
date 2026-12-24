package ai.neargo.shop.spi.product.industry;

import java.util.List;

/**
 * 行业给商品附加的档案（TDD-餐饮F1商品并入prd §2.2）：标题、价格、库存仍是商品自己的，档案只放行业属性。
 *
 * <p>档案有自己的版本号，写档案不动商品的乐观锁版本。写方法和带锁的读必须在调用方已开的商品事务里。
 */
public interface IndustryGoodsPort {
    /** {@code content} 是行业自己定义的 JSON 对象，商品侧原样保存、不解释。 */
    record Profile(String entityNo, String goodsNo, String content, long version) { }

    /** 没有这件商品或没有档案时返回 null。 */
    Profile profile(String entityNo, String industryCode, String goodsNo, boolean lock);

    /** 主体下全部有档案的商品，按商品编号升序。 */
    List<Profile> profiles(String entityNo, String industryCode);

    /** 只要编号；{@code includeDeleted} 时带上已删除的商品（增量同步要回删除标记）。 */
    List<String> profiledGoodsNos(String entityNo, String industryCode, boolean includeDeleted);

    /** 首次建档，版本取 {@code profile.version()}。商品不存在或已有档案返回 false。 */
    boolean createProfile(String industryCode, Profile profile);

    /** 按 {@code profile.version()} 更新，成功后版本加一；版本不对返回 false。 */
    boolean updateProfile(String industryCode, Profile profile);
}
