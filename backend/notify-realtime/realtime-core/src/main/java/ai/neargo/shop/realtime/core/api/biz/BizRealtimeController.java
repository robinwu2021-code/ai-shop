package ai.neargo.shop.realtime.core.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.realtime.core.RealtimeAccess;
import ai.neargo.shop.realtime.core.RealtimeHub;
import ai.neargo.shop.realtime.core.RealtimeProperties;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 门店端（收银 / 服务员 / 厨显 / 叫号屏 / 商家 App）的实时通知入口（TDD-实时通知模块SSE §2.10）。
 * 门店由 {@code X-Store-No} 定；端代码与设备号放请求体。
 */
@RestController
@Profile("api")
public class BizRealtimeController {

    /** 建连：端代码必填；设备端带设备号；{@code bizCodes} 只能收窄 */
    public record StreamRequest(@NotBlank @Size(max = 32) String clientCode, @Size(max = 32) String deviceNo,
                                @Size(max = 20) List<@NotBlank String> bizCodes) { }

    public record Ack(@NotBlank @Size(max = 32) String inboxNo,
                      @NotBlank @Pattern(regexp = "PLAYED|SHOWN|SKIPPED_STALE|FAILED") String result) { }

    public record AckRequest(@NotEmpty @Size(max = 50) List<@Valid Ack> acks) { }

    private final RealtimeHub hub;
    private final RealtimeAccess access;
    private final RealtimeInbox inbox;
    private final RealtimeProperties properties;

    public BizRealtimeController(RealtimeHub hub, RealtimeAccess access, RealtimeInbox inbox,
                                 RealtimeProperties properties) {
        this.hub = hub;
        this.access = access;
        this.inbox = inbox;
        this.properties = properties;
    }

    @PostMapping(value = "/biz/realtime/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public SseEmitter stream(@RequestHeader("Authorization") String authorization,
                             @Valid @RequestBody StreamRequest body, HttpServletResponse response) {
        if (!properties.isEnabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var user = SecurityUtils.currentUser().orElseThrow();
        var subscriber = access.subscriber(user, BizContext.current(), body.clientCode(), body.deviceNo())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var granted = access.grant(subscriber, body.bizCodes());
        if (granted.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return hub.open(subscriber, user, authorization.substring(7), granted);
    }

    /** 端执行（显示 / 播报）后确认收件箱里的消息；同一结果批内一次写 */
    @PostMapping("/biz/realtime/ack")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public Map<String, Object> ack(@Valid @RequestBody AckRequest body) {
        var ctx = BizContext.current();
        String store = ctx.currentStoreNo();
        if (store == null || !ctx.hasStoreAccess(store)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        int acked = 0;
        var byResult = body.acks().stream().collect(java.util.stream.Collectors.groupingBy(Ack::result,
                java.util.stream.Collectors.mapping(Ack::inboxNo, java.util.stream.Collectors.toList())));
        for (var e : byResult.entrySet()) acked += inbox.ack(ctx.merchantNo(), store, e.getValue(), e.getKey());
        return Map.of("acked", acked);
    }
}
