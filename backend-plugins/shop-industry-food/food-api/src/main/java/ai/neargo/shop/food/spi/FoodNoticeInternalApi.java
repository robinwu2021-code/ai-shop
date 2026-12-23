package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

/**
 * 门店通知与顾客叫人的内部接口：独立部署时消费者、页面端点与清理任务在网关侧，表在餐饮服务。
 */
public interface FoodNoticeInternalApi {
    String ROOT = "/internal/food/notice";

    record Store(String entityNo, String storeNo) {}

    record RuleSave(String entityNo, String storeNo, String actor, RuleReq rule) {}

    record Claim(String entityNo, String storeNo, String actor, String deviceNo) {}

    record Acknowledge(String entityNo, String storeNo, String actor, AckReq ack) {}

    record Limit(int limit) {}

    /** 新生成或标过期的条数。 */
    record Count(int count) {}

    record Call(CartAccess access, CallReq request) {}

    @PostExchange(ROOT + "/rules")
    List<RuleVO> rules(@RequestBody Store request);

    @PostExchange(ROOT + "/rule-save")
    RuleVO saveRule(@RequestBody RuleSave request);

    @PostExchange(ROOT + "/claim")
    List<NoticeVO> claim(@RequestBody Claim request);

    @PostExchange(ROOT + "/acknowledge")
    NoticeVO acknowledge(@RequestBody Acknowledge request);

    @PostExchange(ROOT + "/ingest")
    Count ingest(@RequestBody OutboxEnvelope event);

    @PostExchange(ROOT + "/expire")
    Count expire(@RequestBody Limit request);

    @PostExchange(ROOT + "/call")
    CallVO call(@RequestBody Call request);
}
