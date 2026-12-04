package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.support.InvEnums;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/**
 * 精确计划 / 生产扣料 / 物料目录的业主核对（§2.32）：业主取自凭证，请求体里的商家号必须就是这个业主的宿主编号 ——
 * 商城的记录里带着商家号，又参与摘要，不能拿 A 商家的凭证去动 B 商家的计划。
 */
final class ExactOwner {

    private ExactOwner() {
    }

    static void require(OwnerMapper owners, String ownerId, String entityNo) {
        InvOwner owner = owners.selectOne(Wrappers.<InvOwner>lambdaQuery().eq(InvOwner::getOwnerId, ownerId));
        if (owner == null || entityNo == null || !entityNo.equals(owner.getExternalRef())
                || !InvEnums.MasterStatus.ACTIVE.equals(owner.getStatus())) {
            throw InventoryException.of(InventoryError.FORBIDDEN, "entityNo");
        }
    }
}
