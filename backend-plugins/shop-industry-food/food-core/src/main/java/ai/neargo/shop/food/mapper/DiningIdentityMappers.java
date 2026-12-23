package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.food.entity.IndOrderDevice;

/** 点餐屏登记用的持久层；代客授权在会话行上，防重在 fnb_operation_receipt。 */
public final class DiningIdentityMappers {
    private DiningIdentityMappers() {}

    public interface DeviceMapper extends IndustryTableMapper<IndOrderDevice> {}
}
