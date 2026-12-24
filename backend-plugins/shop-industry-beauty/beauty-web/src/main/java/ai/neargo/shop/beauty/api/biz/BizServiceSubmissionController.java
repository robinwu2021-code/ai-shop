package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.WorkOrderTarget;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.CheckoutQuoteVO;
import ai.neargo.shop.beauty.dto.ResumeSubmissionReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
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

    /** 收款前试算：请求体同送审 {@code /service-submission/create}，只读，不要幂等键。 */
    @PostMapping("/service-submission/quote")
    public CheckoutQuoteVO quoteServices(
            @Valid @RequestBody WorkOrderTarget<SubmitServicesReq> req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().quoteForWorkOrder(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getBody());
    }

    /** 服务提交详情：{@code GET /service-submission/get?submissionNo=}。 */
    @GetMapping("/service-submission/get")
    public ServiceSubmissionVO getSubmission(
            @RequestParam @NotBlank @Size(max = 32) String submissionNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().getSubmission(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), submissionNo);
    }

    /** 服务单上还在进行的结账：{@code GET /service-submission/list?workOrderNo=}，换机器或重开后按它接着做。 */
    @GetMapping("/service-submission/list")
    public List<ServiceSubmissionVO> listActive(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().listActive(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 接着做一次结账：重复点也只有一张单，不要幂等键。 */
    @PostMapping("/service-submission/resume")
    public ServiceSubmissionVO resume(
            @Valid @RequestBody ResumeSubmissionReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return serviceSubmissionService.getObject().resume(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req.submissionNo());
    }
}
