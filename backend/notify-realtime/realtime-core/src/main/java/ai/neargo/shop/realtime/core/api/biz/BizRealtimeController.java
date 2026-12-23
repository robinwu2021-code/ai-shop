package ai.neargo.shop.realtime.core.api.biz;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.core.RealtimeAccess;
import ai.neargo.shop.realtime.core.RealtimeHub;
import ai.neargo.shop.realtime.core.RealtimeInboxAccess;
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
import java.util.Set;

import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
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

    /** 拉取：同建连，但要写明领哪些业务 */
    public record ClaimRequest(@NotBlank @Size(max = 32) String clientCode, @Size(max = 32) String deviceNo,
                               @NotEmpty @Size(max = 20) List<@NotBlank String> bizCodes) { }

    public record Ack(@NotBlank @Size(max = 32) String inboxNo,
                      @NotBlank @Pattern(regexp = "PLAYED|SHOWN|SKIPPED_STALE|FAILED") String result) { }

    public record AckRequest(@NotEmpty @Size(max = 50) List<@Valid Ack> acks) { }

    private final RealtimeHub hub;
    private final RealtimeAccess access;
    private final RealtimeInbox inbox;
    private final RealtimeInboxAccess messages;
    private final RealtimeProperties properties;

    public BizRealtimeController(RealtimeHub hub, RealtimeAccess access, RealtimeInbox inbox,
                                 RealtimeInboxAccess messages, RealtimeProperties properties) {
        this.hub = hub;
        this.access = access;
        this.inbox = inbox;
        this.messages = messages;
        this.properties = properties;
    }

    @PostMapping(value = "/biz/realtime/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public SseEmitter stream(@RequestHeader("Authorization") String authorization,
                             @Valid @RequestBody StreamRequest body, HttpServletResponse response) {
        var user = SecurityUtils.currentUser().orElseThrow();
        var subscriber = subscriber(user, body.clientCode(), body.deviceNo());
        var granted = granted(subscriber, body.bizCodes());
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return hub.open(subscriber, user, authorization.substring(7), granted);
    }

    /** 推送连不上时来领：与推送抢同一个租约，内容同 {@code message} 帧，确认也走 {@code /biz/realtime/ack} */
    @PostMapping("/biz/realtime/inbox/claim")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public Map<String, Object> claim(@Valid @RequestBody ClaimRequest body) {
        var user = SecurityUtils.currentUser().orElseThrow();
        var subscriber = subscriber(user, body.clientCode(), body.deviceNo());
        return Map.of("messages", messages.pull(subscriber, granted(subscriber, body.bizCodes())));
    }

    private RealtimeSubscriber subscriber(LoginUser user, String clientCode, String deviceNo) {
        if (!properties.isEnabled()) throw BizException.of(ErrorCode.NOT_FOUND);
        return access.subscriber(user, BizContext.current(), clientCode, deviceNo)
                .orElseThrow(() -> BizException.of(ErrorCode.FORBIDDEN));
    }

    private Set<String> granted(RealtimeSubscriber subscriber, List<String> bizCodes) {
        var granted = access.grant(subscriber, bizCodes);
        if (granted.isEmpty()) throw BizException.of(ErrorCode.FORBIDDEN);
        return granted;
    }

    /** 端执行（显示 / 播报）后确认收件箱里的消息；同一结果批内一次写 */
    @PostMapping("/biz/realtime/ack")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public Map<String, Object> ack(@Valid @RequestBody AckRequest body) {
        var ctx = BizContext.current();
        String store = ctx.currentStoreNo();
        if (store == null || !ctx.hasStoreAccess(store)) throw BizException.of(ErrorCode.FORBIDDEN);
        int acked = 0;
        var byResult = body.acks().stream().collect(java.util.stream.Collectors.groupingBy(Ack::result,
                java.util.stream.Collectors.mapping(Ack::inboxNo, java.util.stream.Collectors.toList())));
        for (var e : byResult.entrySet()) acked += inbox.ack(ctx.merchantNo(), store, e.getValue(), e.getKey());
        return Map.of("acked", acked);
    }
}
