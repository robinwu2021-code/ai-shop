package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.lifecycle.ServiceSlotLifecycle;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/** Reservation owner holds the appointment lock before local draft/capacity release. */
@Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, propagation = Propagation.MANDATORY)
public class ReservationPreorderLifecycle {
    private final FoodBusinessOperationsMapper mapper;
    private final ServiceSlotLifecycle slots;

    public ReservationPreorderLifecycle(
            FoodBusinessOperationsMapper mapper, ServiceSlotLifecycle slots) {
        this.mapper = mapper;
        this.slots = slots;
    }

    public void cancelled(
            String entity, String store, String reservation, String actor, String reason) {
        for (var row : mapper.reservationActivePreorders(entity, store, reservation)) {
            if (!Set.of("DRAFT", "READY").contains(row.get("status")))
                throw BizException.of(ErrorCode.CONFLICT);
            slots.releaseCart(entity, store, actor, row.text("preorder_no"));
            if (row.get("cart_no") != null)
                slots.releaseCart(entity, store, actor, row.text("cart_no"));
            if (mapper.cancelReservationPreorder(entity, row.text("preorder_no"), reason, actor)
                    != 1) throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 没点过菜就取消开桌：放进旧桌车里、还没下单的退回草稿，下次入座重新放。 */
    public void unseated(String entity, String store, String reservation, String actor) {
        for (var row : mapper.reservationActivePreorders(entity, store, reservation)) {
            if ("DRAFT".equals(row.get("status")) || row.get("batch_no") != null) continue;
            if (row.get("cart_no") != null)
                slots.releaseCart(entity, store, actor, row.text("cart_no"));
            mapper.redraftReservationPreorder(entity, row.text("preorder_no"), actor);
        }
    }
}
