package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CatalogQuery;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CatalogVO;

/** Reads published restaurant display using resolved staff, public-store or original guest credentials. */
public interface CatalogService {
    CatalogVO read(String entity, String store, CatalogQuery query);
    /** Uses the original capacity-reserved cart time, never a caller supplied preview clock. */
    default CatalogVO scheduledCart(String entity, String store, String cartNo) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    CatalogVO publicCatalog(String store, String fulfillment);
    CatalogVO guest(String store, String session, String access, String buyer);

    /**
     * 给人看的那一份：要扣库存、送单一定被拒的菜，改成端上已认得的「不能点」（TDD-餐饮点菜页标出不能卖的菜）。
     * 只在对外返回前调；购物车与报价读原来那份，标记不能进报价依据。拿不到商品设置的部署原样返回。
     *
     * @param entity 顾客端没有，传空，由门店查
     */
    default CatalogVO markUnsellable(String entity, CatalogVO catalog) {
        return catalog;
    }
}
