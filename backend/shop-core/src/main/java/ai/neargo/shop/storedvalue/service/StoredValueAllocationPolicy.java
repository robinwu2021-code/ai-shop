package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import java.util.ArrayList;
import java.util.List;

/**
 * 一笔付款从哪几批里出、各出多少本金和赠金：先入账的先用；一批里按充值时本金与赠金的比例拆，赠金向下取整，
 * 哪一项不够就由另一项补。例：充 1000 送 100，扣 550 是本金 500、赠金 50。
 */
public final class StoredValueAllocationPolicy {

    private StoredValueAllocationPolicy() {
    }

    /** @param lots 按入账先后排好；冻结中的部分不能再用 */
    public static List<Change> allocate(List<SvLot> lots, long amount) {
        List<Change> out = new ArrayList<>();
        long left = amount;
        for (SvLot lot : lots) {
            if (left == 0) break;
            long principalLeft = lot.getPrincipalAmount() - lot.getHeldPrincipalAmount();
            long bonusLeft = lot.getBonusAmount() - lot.getHeldBonusAmount();
            long use = Math.min(left, principalLeft + bonusLeft);
            if (use <= 0) continue;
            long origin = lot.getOriginPrincipalAmount() + lot.getOriginBonusAmount();
            long bonus = Math.min(bonusLeft, Math.multiplyExact(use, lot.getOriginBonusAmount()) / origin);
            long principal = Math.min(principalLeft, use - bonus);
            out.add(new Change(lot, principal, use - principal));
            left -= use;
        }
        if (left > 0) throw BizException.of(ErrorCode.SV_BALANCE_INSUFFICIENT);
        return out;
    }
}
