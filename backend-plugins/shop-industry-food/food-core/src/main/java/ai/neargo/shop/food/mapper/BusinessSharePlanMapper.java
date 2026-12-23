package ai.neargo.shop.food.mapper;

import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.food.entity.FnbBusinessSharePlan;


import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;


/** 平分方案与它要看的退菜，都在交易库。 */
public interface BusinessSharePlanMapper extends TradeTableMapper<FnbBusinessSharePlan> {
    /** 批次名下还没了结的退菜；退菜单自己带批次号，不去行业库联菜品行。 */
    @Select("SELECT COUNT(*) FROM fnb_return r WHERE r.tenant_no='MAIN' AND r.deleted=0 AND r.entity_no=#{entity}"
            + " AND r.store_no=#{store} AND r.batch_no=#{batch} AND EXISTS (SELECT 1 FROM fnb_return_item i WHERE"
            + " i.tenant_no=r.tenant_no AND i.entity_no=r.entity_no AND i.return_no=r.return_no AND i.deleted=0)"
            + " AND NOT (r.status IN ('REJECTED','CANCELLED') AND r.financial_status IN ('NONE','"
            + FnbReturn.NOT_REQUESTED + "')) AND NOT EXISTS (SELECT 1 FROM fnb_return_amendment a WHERE"
            + " a.entity_no=r.entity_no AND a.store_no=r.store_no AND a.return_no=r.return_no"
            + " AND a.status='CONFIRMED' AND a.deleted=0)")
    long blockingReturns(
            @Param("entity") String entity,
            @Param("store") String store,
            @Param("batch") String batch);
}
