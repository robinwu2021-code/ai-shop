package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.food.spi.CheckGiftInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 赠菜的内部入口，只给已核过登录的店员接口调。 */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, fallback = 409, coded = true, on = {
        @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalCheckGiftController {
    private final CheckGiftService service;

    public InternalCheckGiftController(CheckGiftService service) {
        this.service = service;
    }

    @PostMapping(CheckGiftInternalApi.GIFT_PATH)
    public GiftResultVO gift(@Valid @RequestBody CheckGiftInternalApi.Gift c) {
        return service.gift(c.entityNo(), c.storeNo(), c.actorNo(), c.definition(), c.requesterNo(), c.key());
    }

    @PostMapping(CheckGiftInternalApi.REVOKE_PATH)
    public GiftResultVO revoke(@Valid @RequestBody CheckGiftInternalApi.Revoke c) {
        return service.revoke(c.entityNo(), c.storeNo(), c.actorNo(), c.definition(), c.requesterNo(), c.key());
    }

    @PostMapping(CheckGiftInternalApi.LIST_PATH)
    public PageData<GiftVO> list(@Valid @RequestBody CheckGiftInternalApi.Query c) {
        return service.list(c.entityNo(), c.storeNo(), c.actorNo(), c.definition());
    }
}
