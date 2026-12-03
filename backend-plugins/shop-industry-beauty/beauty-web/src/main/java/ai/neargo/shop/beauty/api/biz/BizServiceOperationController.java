package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.OperationRef;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.OperationVO;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public ingress derives scope and identity exclusively from the current authenticated context. */
@RestController("beautyBizServiceOperationController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizServiceOperationController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<ServiceOperationQueryService> serviceOperationQueryService;
    private final ObjectProvider<ServiceOperationRecoveryService> serviceOperationRecoveryService;
    private final ObjectProvider<StoreDirectoryPort> directories;
    public BizServiceOperationController(ObjectProvider<ServiceOperationQueryService>
            serviceOperationQueryService, ObjectProvider<ServiceOperationRecoveryService>
            serviceOperationRecoveryService, ObjectProvider<StoreDirectoryPort> directories) {
        this.serviceOperationQueryService = serviceOperationQueryService;
        this.serviceOperationRecoveryService = serviceOperationRecoveryService;
        this.directories = directories;
    }

    /** 操作结果：{@code GET /operation?operationNo=}。 */
    @GetMapping("/operation")
    public OperationVO getOperation(
            @RequestParam @NotBlank @Size(max = 32) String operationNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceOperationQueryService.getObject().getOperation(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), operationNo);
    }

    /** 恢复操作：body {@code {operationNo}}。 */
    @PostMapping("/operation/recoveries")
    public OperationVO recoverOperation(@Valid @RequestBody OperationRef req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return recover(req.operationNo(), requestedStore);
    }

    // ---- 旧路径（编号在路径里），弃用

    @Deprecated
    @GetMapping("/operations/{operationNo}")
    public OperationVO legacyGetOperation(
            @PathVariable("operationNo") @NotBlank @Size(max = 32) String operationNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return getOperation(operationNo, requestedStore);
    }

    @Deprecated
    @PostMapping("/operations/{operationNo}/recoveries")
    public OperationVO legacyRecoverOperation(
            @PathVariable("operationNo") @NotBlank @Size(max = 32) String operationNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return recover(operationNo, requestedStore);
    }

    private OperationVO recover(String operationNo, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceOperationRecoveryService.getObject().recoverOperation(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), operationNo);
    }
}
