package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.food.entity.FnbCartDelivery;

/** 与购物车同库，保证版本校验和原始资料写入在同一事务提交。 */
public interface DiningDeliveryMapper extends IndustryTableMapper<FnbCartDelivery> {}
