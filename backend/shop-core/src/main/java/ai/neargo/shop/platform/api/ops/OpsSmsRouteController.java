package ai.neargo.shop.platform.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.spi.notify.SmsRouting;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 短信路由只读：区号 → 渠道 → 本部署是否就绪。改路由走配置 {@code shop.sms.routes}（TDD-短信按号码区号路由） */
@Profile("ops")
@RestController
public class OpsSmsRouteController {
    private final SmsRouting routing;

    public OpsSmsRouteController(SmsRouting routing) {
        this.routing = routing;
    }

    @GetMapping("/ops/sms/routes")
    @PreAuthorize("@perm.can('" + Perms.SYSTEM_PARAM_READ + "')")
    public List<SmsRouting.Route> routes() {
        return routing.routes();
    }
}
