package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.StoreAuditQuery;
import ai.neargo.shop.beauty.dto.StoreAuditVO;
import ai.neargo.shop.common.PageData;

/** 店里能查本店的操作记录（TDD-店内操作记录查询），从新到旧。必须在事务外调用。 */
public interface StoreAuditService {
    /** 要有看本店订单与金额的权限：默认是店主和店长。 */
    PageData<StoreAuditVO> list(String entityNo, String storeNo, String actorNo, StoreAuditQuery query, int page,
            int size);
}
