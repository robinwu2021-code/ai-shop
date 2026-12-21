package ai.neargo.shop.realtime.core.api.mp;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.realtime.core.RealtimeAccess;
import ai.neargo.shop.realtime.core.RealtimeHub;
import ai.neargo.shop.realtime.core.RealtimeProperties;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 顾客端（H5 / 小程序）的实时通知入口（TDD-实时通知模块SSE §2.10）：不要求店员登录，凭会话凭证建连，
 * 会话由业务域的 {@link ai.neargo.shop.realtime.RealtimeSessionVerifier} 核对（餐饮：入桌会话），
 * 兜底时再核一次，撤了、过期了就推 {@code access_revoked} 后断开。
 *
 * <p>顾客端只有刷新信号（{@code FOOD_TABLE}），没有要确认的消息，所以没有 {@code /mp/realtime/ack}。
 */
@RestController
@Profile("api")
public class MpRealtimeController {

    /** 会话凭证头；顾客现有的会话只有餐饮入桌这一种，沿用它的头名 */
    static final String SESSION_HEADER = "X-Food-Session";

    public record StreamRequest(@NotBlank @Size(max = 32) String clientCode,
                                @NotBlank @Size(max = 64) String sessionNo,
                                @Size(max = 20) List<@NotBlank String> bizCodes) { }

    private final RealtimeHub hub;
    private final RealtimeAccess access;
    private final RealtimeProperties properties;

    public MpRealtimeController(RealtimeHub hub, RealtimeAccess access, RealtimeProperties properties) {
        this.hub = hub;
        this.access = access;
        this.properties = properties;
    }

    @PostMapping(value = "/mp/realtime/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody StreamRequest body,
                             @RequestHeader(value = SESSION_HEADER, required = false) @Size(max = 128) String token,
                             HttpServletRequest request, HttpServletResponse response) {
        if (!properties.isEnabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!request.getParameterMap().isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String buyer = SecurityUtils.currentUser().filter(LoginUser::isConsumer).map(LoginUser::userNo).orElse(null);
        var subscriber = access.customer(body.clientCode(), body.sessionNo(), token, buyer)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var granted = access.grant(subscriber, body.bizCodes());
        if (granted.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return hub.open(subscriber, granted,
                current -> access.customer(body.clientCode(), body.sessionNo(), token, buyer));
    }
}
