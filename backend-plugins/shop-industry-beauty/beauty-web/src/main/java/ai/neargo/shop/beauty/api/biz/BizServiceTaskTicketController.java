package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.PrintServiceTaskTicketReq;
import ai.neargo.shop.beauty.dto.ReprintServiceTaskTicketReq;
import ai.neargo.shop.beauty.service.ServiceTaskTicketService;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.print.api.PrintEndpoint;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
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
 * 技师看、印自己的任务单（TDD-美业核心流程补齐-第三批）。判权在服务层：只凭「做自己的任务」，不要打印中心的权限。
 * 打印中心没开、或美业单独部署时没有这项服务。
 */
@RestController("beautyBizServiceTaskTicketController")
@ConditionalOnBeautyWebEnabled
@Profile("api")
@PrintEndpoint
@RequestMapping("/biz/x/beauty/service-task-ticket")
public class BizServiceTaskTicketController {
    private final ObjectProvider<ServiceTaskTicketService> tickets;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizServiceTaskTicketController(ObjectProvider<ServiceTaskTicketService> tickets,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.tickets = tickets;
        this.directories = directories;
    }

    @GetMapping("/list")
    public List<TicketVO> list(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestParam @NotBlank @Size(max = 64) String workOrderNo) {
        return service(requestedStore).list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), workOrderNo);
    }

    @PostMapping("/print")
    public TicketVO print(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @Valid @RequestBody PrintServiceTaskTicketReq request) {
        return service(requestedStore).print(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request);
    }

    @PostMapping("/reprint")
    public TicketVO reprint(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @Valid @RequestBody ReprintServiceTaskTicketReq request) {
        return service(requestedStore).reprint(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request, idempotencyKey);
    }

    private ServiceTaskTicketService service(String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        var service = tickets.getIfAvailable();
        if (service == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
