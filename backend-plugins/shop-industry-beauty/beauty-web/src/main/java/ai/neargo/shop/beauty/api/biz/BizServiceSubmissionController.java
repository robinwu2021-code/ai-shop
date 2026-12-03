package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.SubmissionTarget;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.RecoverSubmissionReq;
import ai.neargo.shop.beauty.dto.RecoveryRequestVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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

/**
 * Current authenticated identity and trusted store scope are the only authority passed to owners.
 */
@RestController("beautyBizServiceSubmissionController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizServiceSubmissionController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<ServiceSubmissionService> serviceSubmissionService;
    private final ObjectProvider<StoreDirectoryPort> directories;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public BizServiceSubmissionController(
            ObjectProvider<ServiceSubmissionService> serviceSubmissionService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.serviceSubmissionService = serviceSubmissionService;
        this.directories = directories;
    }

    /** 服务提交详情：{@code GET /service-submission?submissionNo=}。 */
    @GetMapping("/service-submission")
    public ServiceSubmissionVO getSubmission(
            @RequestParam @NotBlank @Size(max = 32) String submissionNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().getSubmission(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), submissionNo);
    }

    /** 申请恢复：body {@code {submissionNo, expectedRevision, reason}}。 */
    @PostMapping("/service-submission/recovery-requests")
    public RecoveryRequestVO requestSubmissionRecovery(
            @Valid @RequestBody SubmissionTarget<RecoverSubmissionReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return recover(req.getSubmissionNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    // ---- 旧路径（编号在路径里），弃用

    @Deprecated
    @GetMapping("/service-submissions/{submissionNo}")
    public ServiceSubmissionVO legacyGetSubmission(
            @PathVariable("submissionNo") @NotBlank @Size(max = 32) String submissionNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return getSubmission(submissionNo, requestedStore);
    }

    @Deprecated
    @PostMapping("/service-submissions/{submissionNo}/recovery-requests")
    public RecoveryRequestVO legacyRequestSubmissionRecovery(
            @PathVariable("submissionNo") @NotBlank @Size(max = 32) String submissionNo,
            @Valid @RequestBody RecoverSubmissionReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return recover(submissionNo, req, idempotencyKey, requestedStore);
    }

    private RecoveryRequestVO recover(String submissionNo, RecoverSubmissionReq req, String key,
            String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().requestSubmissionRecovery(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), submissionNo, req, key);
    }
}
