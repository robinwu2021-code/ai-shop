package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanListVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanVO;
import ai.neargo.shop.storedvalue.entity.SvPlan;

/** 门店储值方案（充多少送多少）。只在建它的那家店可见、可用。 */
public interface StoredValuePlanService {

    PlanListVO list(String entityNo, String storeNo);

    PlanVO get(String entityNo, String storeNo, String planNo);

    PlanVO create(CreateCmd cmd);

    /** 停用只挡住新的充值，已经到账的余额照常用 */
    PlanVO changeStatus(String entityNo, String storeNo, String planNo, boolean active);

    /** 充值时用的方案，停用了就拒绝 */
    SvPlan requireActive(String entityNo, String storeNo, String planNo);

    /** @param requestKey 同一家店同一个键只建一个；空 = 每次都新建 */
    record CreateCmd(String entityNo, String storeNo, String operatorNo, String title, long principalMinor,
                     long bonusMinor, String requestKey) {
    }
}
