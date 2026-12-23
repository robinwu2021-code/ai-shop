package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CloseServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.RejectServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;
import ai.neargo.shop.beauty.service.ServiceAftersaleService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 做过的服务项目退款或补做（TDD-美业售后与按量退）。门店与身份只取当前认证上下文；判权在服务层：批准、不批、重试、不再处理要「处理售后」，
 * 提申请本人做的也行。
 */
@RestController("beautyBizServiceAftersaleController")
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty/service-aftersale")
public class BizServiceAftersaleController {
    private final ObjectProvider<ServiceAftersaleService> aftersales;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizServiceAftersaleController(ObjectProvider<ServiceAftersaleService> aftersales,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.aftersales = aftersales;
        this.directories = directories;
    }

    /** 提之前看能退多少、默认退多少。 */
    @GetMapping("/quote/get")
    public ServiceAftersaleQuoteVO quote(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestParam @NotBlank @Size(max = 64) String workOrderNo,
            @RequestParam @NotBlank @Size(max = 64) String taskNo) {
        return service(requestedStore).quote(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), workOrderNo, taskNo);
    }

    @PostMapping("/create")
    public ServiceAftersaleVO create(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @Valid @RequestBody CreateServiceAftersaleReq request) {
        return service(requestedStore).create(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request, idempotencyKey);
    }

    /** {@code open=true} 只给还要处理的；{@code workOrderNo} 不给就是全店。 */
    @GetMapping("/list")
    public List<ServiceAftersaleVO> list(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestParam(defaultValue = "false") boolean open,
            @RequestParam(required = false) @Size(max = 64) String workOrderNo) {
        return service(requestedStore).list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), open, workOrderNo);
    }

    @GetMapping("/get")
    public ServiceAftersaleVO get(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestParam @NotBlank @Size(max = 64) String aftersaleNo) {
        return service(requestedStore).get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), aftersaleNo);
    }

    @PostMapping("/approve")
    public ServiceAftersaleVO approve(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody ApproveServiceAftersaleReq request) {
        return service(requestedStore).approve(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    @PostMapping("/reject")
    public ServiceAftersaleVO reject(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody RejectServiceAftersaleReq request) {
        return service(requestedStore).reject(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    /** 没退成的再退一次。 */
    @PostMapping("/retry")
    public ServiceAftersaleVO retry(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody ServiceAftersaleActionReq request) {
        return service(requestedStore).retry(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    /** 没退成的不再处理。 */
    @PostMapping("/close")
    public ServiceAftersaleVO close(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody CloseServiceAftersaleReq request) {
        return service(requestedStore).close(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    /** 已补做。 */
    @PostMapping("/complete")
    public ServiceAftersaleVO complete(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody ServiceAftersaleActionReq request) {
        return service(requestedStore).complete(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    private ServiceAftersaleService service(String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return aftersales.getObject();
    }
}
