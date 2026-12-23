package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.dto.ReplaceOptionGroupItemsReq;
import ai.neargo.shop.food.dto.OptionGroupMutationVO;
import ai.neargo.shop.food.dto.UpdateOptionGroupReq;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.CreateOptionGroupResultVO;
import ai.neargo.shop.food.dto.ListOptionGroupsQuery;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.OptionGroupResultVO;

/** Manages reusable entity-owned selection definitions, without conferring sale or inventory authority. */
public interface OptionGroupService {
    /** Replaces the editable definition atomically after remote authority checks outside the local transaction. */
    OptionGroupMutationVO replaceOptionGroupItems(String entityNo, String storeNo, String groupNo,
            String actorNo, ReplaceOptionGroupItemsReq req, String idempotencyKey);

    /** 改名称与可选数量，回到草稿；已有条目放不进新上限时拒绝。 */
    OptionGroupMutationVO updateOptionGroup(String entityNo, String storeNo, String actorNo,
            UpdateOptionGroupReq req, String idempotencyKey);

    /** Creates one draft with durable audit, configuration event and idempotent receipt in the same transaction. */
    CreateOptionGroupResultVO createOptionGroup(String entityNo, String storeNo, String actorNo,
            CreateOptionGroupReq req, String idempotencyKey);

    /** Reads an entity-scoped working head with real ordered children, not its published execution revision. */
    OptionGroupResultVO getOptionGroup(String entityNo, String storeNo, String configNo);

    /** Applies ownership before SQL count and pagination, then batch-loads the page's children. */
    PageData<OptionGroupConfigVO> listOptionGroups(String entityNo, String storeNo, ListOptionGroupsQuery query);

    /** 停用口味组：不再进新草稿与新发布；被引用不拦，已发布的版本和已下的单不受影响。 */
    OptionGroupMutationVO setStatusOptionGroup(String entityNo, String storeNo, String actorNo, SetConfigStatusReq req,
            String idempotencyKey);
}
