package ai.neargo.shop.portal.biz;

import ai.neargo.shop.print.api.PrintActorResolver;
import ai.neargo.shop.print.api.PrintTicketService;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportVO;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.PrintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.ReprintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 收银端的小票：按业务单号查、要一张、补打、回报本机兜底打印（TDD-零售小票并入打印任务 §2.7）。
 * 路径固定不带参数；门店取 {@code X-Store-No}。
 */
@Profile("api")
@ai.neargo.shop.print.api.PrintEndpoint
@RestController
@Validated
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class BizPrintTicketController {
    private final PrintTicketService tickets;
    private final PrintActorResolver actors;

    public BizPrintTicketController(PrintTicketService tickets, PrintActorResolver actors) {
        this.tickets = tickets;
        this.actors = actors;
    }

    @PreAuthorize("@perm.canBiz('biz:print:read')")
    @GetMapping("/biz/print/ticket/list")
    public List<TicketVO> list(
            @RequestParam("sourceNo") @NotBlank @Size(max = 64) String sourceNo,
            @RequestParam(value = "scene", required = false) @Size(max = 32) String scene) {
        return tickets.list(sourceNo, scene, actors.merchant(null));
    }

    @PreAuthorize("@perm.canBiz('biz:print:submit')")
    @PostMapping("/biz/print/ticket/print")
    public TicketVO print(@Valid @RequestBody PrintTicketReq request) {
        return tickets.print(request, actors.merchant(null));
    }

    @PreAuthorize("@perm.canBiz('biz:print:reprint')")
    @PostMapping("/biz/print/ticket/reprint")
    public TicketVO reprint(
            @Valid @RequestBody ReprintTicketReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        return tickets.reprint(request, actors.merchant(idempotencyKey));
    }

    @PreAuthorize("@perm.canBiz('biz:print:submit')")
    @PostMapping("/biz/print/ticket/local/report")
    public LocalPrintReportVO reportLocalPrint(@Valid @RequestBody LocalPrintReportReq request) {
        return tickets.reportLocalPrint(request, actors.merchant(null));
    }
}
