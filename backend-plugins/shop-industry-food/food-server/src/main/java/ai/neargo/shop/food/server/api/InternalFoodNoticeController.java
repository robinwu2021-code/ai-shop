package ai.neargo.shop.food.server.api;

import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.spi.FoodNoticeInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 门店通知与顾客叫人的内部接口：独立部署时网关侧的消费者、页面端点与清理任务调过来。 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class InternalFoodNoticeController {
    private final FoodNoticeService service;
    private final FoodServiceCallService calls;
    private final String token;

    public InternalFoodNoticeController(FoodNoticeService service, FoodServiceCallService calls,
            @Value("${shop.services.internal-token:}") String token) {
        this.service = service;
        this.calls = calls;
        this.token = token;
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/rules")
    public ResponseEntity<?> rules(@RequestBody FoodNoticeInternalApi.Store c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> service.rules(c.entityNo(), c.storeNo()));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/rule-save")
    public ResponseEntity<?> saveRule(@RequestBody FoodNoticeInternalApi.RuleSave c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> service.saveRule(c.entityNo(), c.storeNo(), c.actor(), c.rule()));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/claim")
    public ResponseEntity<?> claim(@RequestBody FoodNoticeInternalApi.Claim c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> service.claim(c.entityNo(), c.storeNo(), c.actor(), c.deviceNo()));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/acknowledge")
    public ResponseEntity<?> acknowledge(@RequestBody FoodNoticeInternalApi.Acknowledge c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> service.acknowledge(c.entityNo(), c.storeNo(), c.actor(), c.ack()));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/ingest")
    public ResponseEntity<?> ingest(@RequestBody OutboxEnvelope c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> new FoodNoticeInternalApi.Count(service.ingest(c)));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/expire")
    public ResponseEntity<?> expire(@RequestBody FoodNoticeInternalApi.Limit c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> new FoodNoticeInternalApi.Count(service.expire(c.limit())));
    }

    @PostMapping(FoodNoticeInternalApi.ROOT + "/call")
    public ResponseEntity<?> call(@RequestBody FoodNoticeInternalApi.Call c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> calls.call(c.access(), c.request()));
    }
}
