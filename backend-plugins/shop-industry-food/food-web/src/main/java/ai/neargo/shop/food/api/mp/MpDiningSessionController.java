package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CartSessionGrantVO;
import ai.neargo.shop.food.dto.DiningSessionVO;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Public bootstrap resolves a hashed table credential before looking up any owner or store. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class MpDiningSessionController {
    private final DiningSessionService service;
    private final StoreDirectoryPort stores;
    public MpDiningSessionController(DiningSessionService service,StoreDirectoryPort stores) {
        this.service=service;this.stores=stores;
    }
    @PostMapping("/mp/x/food/session/start")
    public DiningSessionVO startSession(@Valid @RequestBody StartDiningSessionReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key) {
        var target=service.resolveTableToken(req.tableToken());
        var card=stores.cards(List.of(target.storeNo())).get(target.storeNo());
        if(card==null || !card.active() || !target.entityNo().equals(card.entityNo())
                || !target.storeNo().equals(card.storeNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        return service.startSession(card.entityNo(),card.storeNo(),SecurityUtils.currentUserNoOrNull(),req,key)
                .withStoreName(card.storeName());
    }
    @PostMapping("/mp/x/food/session/end")
    public OperationResultVO endSession(@Valid @RequestBody SessionCommands.End req,
            @RequestHeader("X-Food-Session") @NotBlank @Size(max=128) String access,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key) {
        return service.endSession(req.sessionNo(),access,SecurityUtils.currentUserNoOrNull(),key);
    }
    /** 首位扫码者开台；门店没开这项设定时服务会拒绝。 */
    @PostMapping("/mp/x/food/session/open-check")
    public CartSessionGrantVO openCheck(@Valid @RequestBody SessionCommands.OpenCheck req,
            @RequestHeader("X-Food-Session") @NotBlank @Size(max=128) String access,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key) {
        return service.openCheck(req.sessionNo(),access,SecurityUtils.currentUserNoOrNull(),req.partySize(),key);
    }
}
