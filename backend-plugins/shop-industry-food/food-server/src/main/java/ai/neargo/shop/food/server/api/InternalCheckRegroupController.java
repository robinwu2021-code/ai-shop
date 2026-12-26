package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.spi.CheckRegroupInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 两桌合并、按份拆的内部入口，只给已核过登录的店员接口调。 */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, fallback = 409, coded = true, on = {
        @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalCheckRegroupController {
    private final CheckRegroupService service;

    public InternalCheckRegroupController(CheckRegroupService service) {
        this.service = service;
    }

    @PostMapping(CheckRegroupInternalApi.MERGE_PATH)
    public CheckMergeVO merge(@Valid @RequestBody CheckRegroupInternalApi.Merge c) {
        return service.merge(c.entityNo(), c.storeNo(), c.actorNo(), c.definition(), c.key());
    }

    @PostMapping(CheckRegroupInternalApi.SPLIT_PATH)
    public LineSplitVO split(@Valid @RequestBody CheckRegroupInternalApi.Split c) {
        return service.split(c.entityNo(), c.storeNo(), c.actorNo(), c.definition(), c.key());
    }
}
