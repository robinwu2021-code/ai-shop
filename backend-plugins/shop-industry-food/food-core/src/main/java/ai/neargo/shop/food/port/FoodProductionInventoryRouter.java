package ai.neargo.shop.food.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import java.util.function.Supplier;

/**
 * 出品扣料一律交给库存服务（TDD-餐饮自带库存账退役）。没有库存实现的形态报「本形态不可用」。
 * 带处置（RESALE/LOSS）的冲回要库存服务自己支持，这里不接受。
 */
public final class FoodProductionInventoryRouter implements InventoryProductionPort {
    private final Supplier<InventoryProductionPort> inventory;
    public FoodProductionInventoryRouter(Supplier<InventoryProductionPort> inventory){this.inventory=inventory;}
    @Override public Receipt consume(Command command){return required().consume(command);}
    @Override public Receipt query(Command command){return required().query(command);}
    @Override public Receipt reverse(Reverse command){if(command==null)throw BizException.of(ErrorCode.BAD_REQUEST);
        // A textual reversal reason is not evidence that already prepared materials are resalable.
        if(command.disposition()!=null)throw unsupported();
        return required().reverse(command);}
    public void validateDisposition(Command command,String disposition,String reasonCode,String actor) {
        if(disposition!=null)throw unsupported();
    }
    private InventoryProductionPort required(){var p=inventory.get();if(p==null)throw unsupported();return p;}
    private static BizException unsupported(){return BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);}
}
