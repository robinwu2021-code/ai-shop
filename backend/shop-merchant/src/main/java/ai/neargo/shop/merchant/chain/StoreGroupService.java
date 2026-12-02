package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.chain.ChainOperationModels.StoreGroupItem;
import java.util.List;
import java.util.Map;

/**
 * 连锁内的门店分组（n_base 四域 05 §4.4、09 §5.3）：用于下发范围与区域角色（授权资源 {@code STORE_GROUP}）。
 *
 * <p>只在连锁内：成员须是该连锁的生效成员门店。保存是整组覆盖（不在列表里的分组删除），不留历史。权限 {@code chain.manage}。
 */
public interface StoreGroupService {

    /** 当前连锁的分组：{@code [{groupNo, name, storeNos[], rule, floatBp}]} */
    List<Map<String, Object>> list(Actor a, String chainNo);

    /** 整组覆盖保存，{@code Idempotency-Key} 同键同体重放首次结果；返回保存后的全部分组 */
    List<Map<String, Object>> replace(Actor a, String chainNo, List<StoreGroupItem> groups, String key);
}
