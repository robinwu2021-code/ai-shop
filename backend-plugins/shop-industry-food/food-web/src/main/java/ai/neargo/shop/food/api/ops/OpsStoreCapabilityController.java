package ai.neargo.shop.food.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.SaveTradingOptionsReq;
import ai.neargo.shop.food.dto.StoreTradingOptionsVO;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 平台逐家门店打开或关掉先付堂食等交易开关（TDD-餐饮先付开放前补齐）。 */
@RestController
@Profile("ops")
@ConditionalOnFoodWebEnabled
@Validated
public class OpsStoreCapabilityController {
    private final StoreOperationService service;
    private final StoreDirectoryPort stores;

    public OpsStoreCapabilityController(StoreOperationService service, StoreDirectoryPort stores) {
        this.service = service;
        this.stores = stores;
    }

    public record Get(@NotBlank @Size(max = 32) String entityNo, @NotBlank @Size(max = 32) String storeNo) {
    }

    public record Save(
            @NotBlank @Size(max = 32) String entityNo,
            @NotBlank @Size(max = 32) String storeNo,
            @JsonUnwrapped @Valid @NotNull SaveTradingOptionsReq options) {
    }

    @PostMapping("/ops/x/food/store-capability/get")
    @PreAuthorize("@perm.can('" + Perms.SYSTEM_INDUSTRY_READ + "')")
    public StoreTradingOptionsVO get(@Valid @RequestBody Get body) {
        OpsStoreScope.require(stores, body.entityNo(), body.storeNo());
        return current(body.entityNo(), body.storeNo());
    }

    @PostMapping("/ops/x/food/store-capability/update")
    @PreAuthorize("@perm.can('" + Perms.SYSTEM_INDUSTRY_UPDATE + "')")
    public StoreTradingOptionsVO save(@Valid @RequestBody Save body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key) {
        OpsStoreScope.require(stores, body.entityNo(), body.storeNo());
        service.saveTradingOptions(body.entityNo(), body.storeNo(), SecurityUtils.currentUserNo(), body.options(),
                key);
        return current(body.entityNo(), body.storeNo());
    }

    private StoreTradingOptionsVO current(String entityNo, String storeNo) {
        return StoreTradingOptionsVO.of(entityNo, storeNo,
                service.getPolicy(entityNo, storeNo, new GetPolicyQuery(null)));
    }
}
