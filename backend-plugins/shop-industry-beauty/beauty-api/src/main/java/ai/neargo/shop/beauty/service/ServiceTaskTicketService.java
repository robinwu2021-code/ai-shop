package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.PrintServiceTaskTicketReq;
import ai.neargo.shop.beauty.dto.ReprintServiceTaskTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
import java.util.List;

/**
 * 技师看、印自己那几项的任务单（TDD-美业核心流程补齐-第三批）。只凭「做自己的任务」，不要打印中心的权限；别人的一概当作没有。
 * 印整张服务单、印别人的，走打印中心自己的接口。
 */
public interface ServiceTaskTicketService {
    /** 这张服务单里派给自己的、没撤掉的各项，一项一张。 */
    List<TicketVO> list(String entityNo, String storeNo, String actorNo, String workOrderNo);

    /** 第一次印；已经印过、内容又没变的不会多出一张。 */
    TicketVO print(String entityNo, String storeNo, String actorNo, PrintServiceTaskTicketReq request);

    /** 补印；同一个请求键只出一张。 */
    TicketVO reprint(String entityNo, String storeNo, String actorNo, ReprintServiceTaskTicketReq request,
            String requestKey);
}
