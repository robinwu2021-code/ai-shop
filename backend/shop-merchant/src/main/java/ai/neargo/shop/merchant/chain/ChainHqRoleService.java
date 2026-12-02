package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import java.util.List;
import java.util.Map;

/** 总部角色（09 §5.3 {@code GET /biz/chain/hq-roles}）：挂在当前连锁（{@code CHAIN}）及其门店分组（{@code STORE_GROUP}）上的生效授权。 */
public interface ChainHqRoleService {

    List<Map<String, Object>> list(Actor a, String chainNo);
}
