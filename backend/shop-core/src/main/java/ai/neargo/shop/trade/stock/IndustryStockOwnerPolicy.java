package ai.neargo.shop.trade.stock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

/** Pure policy; the caller must establish the source through the original industry owner first. */
public final class IndustryStockOwnerPolicy {
    public static final String LEGACY="LEGACY_INVENTORY";
    private IndustryStockOwnerPolicy(){}
    public static String newOwner(String verifiedSourceSystem) {
        if(verifiedSourceSystem==null||verifiedSourceSystem.isBlank())throw conflict();
        return LEGACY;
    }
    public static String frozenOwner(String owner,String originalAuthority) {
        // 餐饮自带库存账已退役（TDD-餐饮自带库存账退役）：FOOD_LOCAL 不再有执行方，拒绝而不是改道
        if(LEGACY.equals(owner))return owner;
        if(owner==null&&"INDUSTRY_INVENTORY_V2".equals(originalAuthority))return LEGACY;
        throw conflict();
    }
    public static void same(String intentOwner,String sourceOwner,String originalAuthority) {
        if(!frozenOwner(intentOwner,originalAuthority).equals(frozenOwner(sourceOwner,originalAuthority)))throw conflict();
    }
    private static BizException conflict(){return BizException.of(ErrorCode.CONFLICT);}
}
