package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.access.AccessStatus;
import ai.neargo.shop.auth.BizContext;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Request-local selection established from fresh host authority before MVC dispatch. */
public record FoundationTarget(String entityNo, String storeNo) {
    private static final String KEY = FoundationTarget.class.getName();

    static void bindAccount(HttpServletRequest request) {
        new FoundationTarget(null, null).checkRequest(request);
    }

    static void bind(HttpServletRequest request, BizContext strict) {
        var target = new FoundationTarget(strict.merchantNo(), strict.currentStoreNo());
        target.checkRequest(request);
        request.setAttribute(KEY, target);
    }

    /**
     * With the overlay disabled, the legacy resolver may fall back to a different store. Verify the
     * explicit request before handing its entity to the application transaction.
     */
    public static String applicationEntity(
            HttpServletRequest request, String bodyEntity, String bodyStore) {
        var requested = request.getHeader(ai.neargo.shop.auth.BizContextFilter.STORE_HEADER);
        var target =
                current()
                        .orElseGet(
                                () ->
                                        requested == null || requested.isBlank()
                                                ? new FoundationTarget(null, null)
                                                : resolvedContext());
        target.checkRequest(request);
        target.check(bodyEntity, bodyStore);
        return target.entityNo();
    }

    /** An existing merchant confirms for the current entity. An initial applicant has none. */
    public static String agreementEntity(
            HttpServletRequest request, String bodyEntity, String bodyStore) {
        var target = current().orElseGet(FoundationTarget::resolvedContext);
        target.checkRequest(request);
        target.check(bodyEntity, bodyStore);
        return target.entityNo();
    }

    private static FoundationTarget resolvedContext() {
        var ctx = BizContext.current();
        return new FoundationTarget(ctx.merchantNo(), ctx.currentStoreNo());
    }

    void checkRequest(HttpServletRequest request) {
        for (String value : java.util.Collections.list(request.getHeaders("X-Store-No")))
            check(null, value);
        for (String value : java.util.Collections.list(request.getHeaders("X-Entity-No")))
            check(value, null);
        for (String value : named(request, "entityNo"))
            check(value, null);
        for (String value : named(request, "storeNo"))
            check(null, value);
    }

    /** 按名字取：固定网址改写后，拼进路径的编号不在参数表里，但仍要核对 */
    private static String[] named(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values == null ? new String[0] : values;
    }

    public static java.util.Optional<FoundationTarget> current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                && attrs.getRequest().getAttribute(KEY) instanceof FoundationTarget target)
            return java.util.Optional.of(target);
        return java.util.Optional.empty();
    }

    public static void requireMatching(String entity, String store) {
        current().ifPresent(t -> t.check(entity, store));
    }

    public void check(String entity, String store) {
        if (entity != null && !entity.isBlank() && !entity.equals(entityNo)
                || store != null && !store.isBlank() && !store.equals(storeNo))
            throw new AccessDenied(AccessStatus.FORBIDDEN);
    }
}
