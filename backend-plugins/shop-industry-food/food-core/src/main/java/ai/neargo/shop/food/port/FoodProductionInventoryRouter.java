package ai.neargo.shop.food.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 出品扣料一律交给库存服务（TDD-餐饮自带库存账退役）。没有库存实现的形态报「本形态不可用」。
 * 冲回可带处置：LOSS 由库存服务记报损（必须有原因码与操作人），RESALE 或不带照常回补（d9cb8d9f0）。
 */
public final class FoodProductionInventoryRouter implements InventoryProductionPort {
    private final Supplier<InventoryProductionPort> inventory;
    public FoodProductionInventoryRouter(Supplier<InventoryProductionPort> inventory){this.inventory=inventory;}
    @Override public Receipt consume(Command command){return required().consume(command);}
    @Override public Receipt query(Command command){return required().query(command);}
    @Override public Receipt reverse(Reverse command){if(command==null)throw BizException.of(ErrorCode.BAD_REQUEST);
        validateDisposition(command.original(),command.disposition(),command.reasonCode(),command.actorNo());
        return required().reverse(command);}
    public void validateDisposition(Command command,String disposition,String reasonCode,String actor) {
        if(disposition==null)return;
        if(!Set.of("RESALE","LOSS").contains(disposition))throw BizException.of(ErrorCode.BAD_REQUEST);
        if("LOSS".equals(disposition)&&(blankOrLonger(reasonCode,32)||blankOrLonger(actor,64)))throw BizException.of(ErrorCode.BAD_REQUEST);
    }
    private static boolean blankOrLonger(String v,int max){return v==null||v.isBlank()||v.length()>max;}
    private InventoryProductionPort required(){var p=inventory.get();if(p==null)throw unsupported();return p;}
    private static BizException unsupported(){return BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);}
}
