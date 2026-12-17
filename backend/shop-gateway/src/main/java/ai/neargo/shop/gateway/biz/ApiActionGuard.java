package ai.neargo.shop.gateway.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.gateway.core.resource.BizLegacyPolicy;
import ai.neargo.shop.gateway.core.resource.PermRule;
import ai.neargo.shop.gateway.iam.resource.JdbcResourceStore;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/** 在 Spring 方法安全层使用 MVC 已匹配的入口和已绑定的参数，不二次解析 HTTP 请求体。 */
@Component
public class ApiActionGuard {
    private static final Logger LOG = LoggerFactory.getLogger(ApiActionGuard.class);
    private final JdbcResourceStore store;
    private final List<Selector> selectors;
    private final LongAdder differences = new LongAdder();

    /** 选择器只接收已知 DTO。试点期间保留原规则作独立对照。 */
    public interface Selector {
        boolean supports(Object body);
        String name();
        String value(Object body);
        String legacyPermission(Object body);
    }

    public ApiActionGuard(JdbcResourceStore store, List<Selector> selectors) {
        this.store = store;
        this.selectors = List.copyOf(selectors);
    }

    /** 仅统计新旧决策不同的次数，日志不写令牌、请求体和交易资料。 */
    public long mismatches() {
        return differences.sum();
    }

    /** 固定动作仍允许未传门店头的历史默认门店请求。显式指定时必须匹配当前授权门店。 */
    public boolean check() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) return false;
        var request = attrs.getRequest();
        var ctx = BizContext.current();
        String selected = request.getHeader(BizContextFilter.STORE_HEADER);
        if (ctx.merchantNo() == null || ctx.merchantNo().isBlank()) return false;
        if (selected != null && (selected.isBlank() || !selected.equals(ctx.currentStoreNo())
                || !ctx.storeNos().contains(selected))) return false;
        if (!(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern)
                || !(request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod handler)) {
            return false;
        }
        String target = ClassUtils.getUserClass(handler.getBeanType()).getName() + "#" + handler.getMethod().getName();
        String method = request.getMethod();
        var legacy = BizLegacyPolicy.find(method, pattern, target).orElse(null);
        if (legacy == null) return false;
        boolean before = legacy.test(ctx::can);
        PermRule policy;
        try {
            policy = store.fixedPermission(method, pattern, target).orElse(null);
        } catch (DataAccessException unavailable) {
            LOG.error("API policy unavailable: {} {} {}", method, pattern, unavailable.getClass().getSimpleName());
            return false;
        }
        boolean after = policy != null && policy.test(ctx::can);
        compare(method, pattern, legacy.kind().name(), before, after);
        if (policy == null) return false;
        if (!before || !after) {
            String missing = (before ? policy : legacy).codes().stream().filter(c -> !ctx.can(c)).findFirst().orElseThrow();
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(missing));
        }
        return true;
    }

    private void compare(String method, String pattern, String selector, boolean before, boolean after) {
        if (before == after) return;
        differences.increment();
        LOG.warn("API policy mismatch: {} {} selector={} legacy={} database={}",
                method, pattern, selector, before, after);
    }

    /** 受管入口不能依赖网关预检模式。即使属主也必须命中有效资源与动作。 */
    public boolean check(Object body) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) return false;
        var request = attrs.getRequest();
        var ctx = BizContext.current();
        String selected = request.getHeader(BizContextFilter.STORE_HEADER);
        if (ctx.merchantNo() == null || selected == null || selected.isBlank()
                || !selected.equals(ctx.currentStoreNo()) || !ctx.storeNos().contains(selected)) return false;
        if (!(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern)
                || !(request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod handler)) {
            return false;
        }
        var matches = selectors.stream().filter(s -> s.supports(body)).toList();
        if (matches.size() != 1) return false;
        var selector = matches.getFirst();
        String value = selector.value(body);
        if (value == null || value.isBlank()) return false;
        String target = ClassUtils.getUserClass(handler.getBeanType()).getName() + "#" + handler.getMethod().getName();
        String legacy = selector.legacyPermission(body);
        boolean before = ctx.can(legacy);
        String code;
        try {
            code = store.actionPermission(request.getMethod(), pattern, target, selector.name(), value).orElse(null);
        } catch (DataAccessException unavailable) {
            LOG.error("API policy unavailable: {} {} {}", request.getMethod(), pattern,
                    unavailable.getClass().getSimpleName());
            return false;
        }
        boolean after = code != null && ctx.can(code);
        compare(request.getMethod(), pattern, selector.name(), before, after);
        if (code == null) return false;
        if (!before || !after) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(before ? code : legacy));
        }
        return true;
    }
}
