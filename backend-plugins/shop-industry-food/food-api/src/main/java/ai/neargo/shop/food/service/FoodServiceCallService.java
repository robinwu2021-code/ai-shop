package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;

/** 顾客叫人；只在嵌入部署时有实现（通知规则与待播也只在那里）。 */
public interface FoodServiceCallService {
    /** 受理一次呼叫并通知门店；同一桌同一种 60 秒内再叫返回上一次的，不再通知。 */
    CallVO call(CartAccess access, CallReq request);
}
