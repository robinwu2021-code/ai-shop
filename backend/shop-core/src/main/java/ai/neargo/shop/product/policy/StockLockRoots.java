package ai.neargo.shop.product.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.PrdStockLock;
import java.util.List;

/** 原始占用行的共用前置核对。 */
public final class StockLockRoots {
    private StockLockRoots() {
    }

    /** 整组原始行都未删才能动占用或余额；有一行被删就整笔拒绝。 */
    public static void requireNotDeleted(List<PrdStockLock> originals) {
        if (originals.stream().anyMatch(row -> !Integer.valueOf(0).equals(row.getDeleted()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
