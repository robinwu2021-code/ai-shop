package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.entity.FnbReturn;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Business sources are deliberately incompatible with the legacy financial command snapshot. */
public final class BusinessReturnDocuments {
    private BusinessReturnDocuments() {}

    /** 退的是哪几份；没分过份的菜不在里面 */
    public static List<String> portionNos(Frozen frozen) {
        return frozen.portions() == null ? List.of()
                : frozen.portions().stream().map(BusinessReturnContracts.PortionReturn::portionNo).toList();
    }

    public static Frozen read(FnbReturn row, ObjectMapper json) {
        if (row == null
                || !FnbReturn.NOT_REQUESTED.equals(row.getFinancialStatus())
                || row.getCoreCaseRef() != null
                || row.getRequestSnapshot() == null) throw conflict();
        try {
            var frozen = json.readValue(row.getRequestSnapshot(), Frozen.class);
            if (frozen == null
                    || !BusinessReturnContracts.KIND.equals(frozen.kind())
                    || frozen.schema() != 1
                    || !Objects.equals(row.getEntityNo(), frozen.entityNo())
                    || !Objects.equals(row.getStoreNo(), frozen.storeNo())
                    || !Objects.equals(row.getBatchNo(), frozen.batchNo())
                    || !Objects.equals(row.getBuyerNo(), frozen.buyerNo())
                    || !Objects.equals(row.getCreatedBy(), frozen.actorNo())
                    || !Objects.equals(row.getReason(), frozen.reason())
                    || frozen.sourceHash() == null
                    || !frozen.sourceHash().matches("[0-9a-f]{64}")
                    // 没有零售订单的后付堂食批次（bindingNo 为空）没有零售的证据可存
                    || frozen.bindingNo() != null
                            && (frozen.ownerRead() == null || frozen.ownerRead().original() == null)
                    || frozen.items().isEmpty()
                    || frozen.items().size() > 256
                    || !Set.of(
                                    FnbReturn.BUSINESS_REQUESTED,
                                    "CANCELLED",
                                    "REJECTED",
                                    FnbReturn.APPROVAL_PENDING,
                                    FnbReturn.APPROVAL_UNKNOWN,
                                    "APPROVED")
                            .contains(row.getStatus())) {
                throw conflict();
            }
            var seen = new HashSet<String>();
            for (var item : frozen.items()) {
                if (item == null
                        || item.foodLineNo() == null
                        || !seen.add(item.foodLineNo())
                        || frozen.bindingNo() != null
                                && (item.mainAllocationNo() == null || item.mainOrderItemId() == null)
                        || item.components().isEmpty()) {
                    throw conflict();
                }
                KitchenQuantityPolicy.positive(item.qty());
                KitchenQuantityPolicy.positive(item.originalQty());
                if (item.qty().compareTo(item.originalQty()) > 0) throw conflict();
            }
            return frozen;
        } catch (JacksonException malformed) {
            throw conflict();
        }
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
