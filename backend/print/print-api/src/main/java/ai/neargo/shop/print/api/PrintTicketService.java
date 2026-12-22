package ai.neargo.shop.print.api;

import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportVO;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.PrintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.ReprintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;

import java.util.List;

/**
 * 收银端的小票入口：手里只有业务单号（门店订单号、以后的班次号），不知道事实号与任务号。
 * 见 TDD-零售小票并入打印任务。
 */
public interface PrintTicketService {
    /** 这张单的每份小票；{@code scene} 为空不过滤。 */
    List<TicketVO> list(String sourceNo, String scene, PrintActor actor);

    /** 自动没出时要一张；同一份事实已有请求的原样返回，不会多出初打。 */
    TicketVO print(PrintTicketReq request, PrintActor actor);

    /** 补打：每调一次生成一张补打任务，记原因、发起人、原任务。 */
    TicketVO reprint(ReprintTicketReq request, PrintActor actor);

    /** 收银机没等到服务端任务、已在本机打了：把这次打印记到对应的任务上。 */
    LocalPrintReportVO reportLocalPrint(LocalPrintReportReq request, PrintActor actor);
}
