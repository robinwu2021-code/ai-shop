package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.DiningPickupContracts.PickupVerificationVO;
import ai.neargo.shop.food.dto.DiningPickupContracts.VerifyPickupReq;

/** Authorized FOOD batch resolves the sole original source/root/suborder reference for trade verification. */
public interface DiningPickupVerificationService {
    default PickupVerificationVO verify(String entity,String store,String actor,String batch,VerifyPickupReq req,String key) {
        return verify(entity,store,actor,batch,req,key,false);
    }
    /** @param mayRelease 操作人有售后权限：后付外带没收清时，可以带 {@code allowUnpaid} 和原因先交餐 */
    PickupVerificationVO verify(String entity,String store,String actor,String batch,VerifyPickupReq req,String key,
            boolean mayRelease);
    PickupVerificationVO get(String entity,String store,String actor,String batch,String key);
}
