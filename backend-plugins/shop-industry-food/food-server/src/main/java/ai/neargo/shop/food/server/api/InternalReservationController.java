package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.ReservationContracts.DetailVO;

import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.ReservationVO;
import ai.neargo.shop.food.service.ReservationService;
import ai.neargo.shop.food.spi.ReservationInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Service-token-only transport; no consumer/merchant session endpoints in the independent server. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 409, codes = ErrorCode.FOOD_TABLE_RESERVED)})
public class InternalReservationController {
    private final ReservationService service;
    public InternalReservationController(ReservationService service) { this.service=service; }
    @PostMapping(ReservationInternalApi.LIST_PATH)
    public PageData<ReservationVO> list(@Valid @RequestBody ReservationInternalApi.Lookup c) {
        return service.listReservations(c.entityNo(),c.storeNo(),c.query());
    }

    @PostMapping(ReservationInternalApi.GET_PATH)
    public DetailVO get(@Valid @RequestBody ReservationInternalApi.NumberLookup c) {
        return service.get(c.entityNo(),c.storeNo(),c.reservationNo());
    }
    @PostMapping(ReservationInternalApi.CREATE_PATH)
    public DetailVO create(@Valid @RequestBody ReservationInternalApi.CreateCommand c) {
        return service.create(c.entityNo(),c.storeNo(),c.actorNo(),c.request(),c.key());
    }
    @PostMapping(ReservationInternalApi.CHANGE_PATH)
    public DetailVO change(@Valid @RequestBody ReservationInternalApi.ChangeCommand c) {
        return service.change(c.entityNo(),c.storeNo(),c.actorNo(),c.reservationNo(),c.request(),c.key());
    }
    @PostMapping(ReservationInternalApi.CANCEL_PATH)
    public DetailVO cancel(@Valid @RequestBody ReservationInternalApi.TransitionCommand c) {
        return service.cancel(c.entityNo(),c.storeNo(),c.actorNo(),c.reservationNo(),c.request(),c.key());
    }
    @PostMapping(ReservationInternalApi.NO_SHOW_PATH)
    public DetailVO noShow(@Valid @RequestBody ReservationInternalApi.TransitionCommand c) {
        return service.noShow(c.entityNo(),c.storeNo(),c.actorNo(),c.reservationNo(),c.request(),c.key());
    }
    @PostMapping(ReservationInternalApi.ARRIVE_PATH)
    public DetailVO arrive(@Valid @RequestBody ReservationInternalApi.ArriveCommand c) {
        return service.arrive(c.entityNo(),c.storeNo(),c.actorNo(),c.reservationNo(),c.request(),c.key());
    }
}
