package ai.neargo.shop.inventory.integration;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 进销存错误码 → 商城错误码。
 *
 * <p><b>除 {@code UNAUTHORIZED} 外，一一对应、逐个与改造前相同</b>：进销存搬出 ai-shop 之前，领域代码抛的就是这些商城码，
 * B 端按码显示文案、调用方按码分支（例：缺货 {@code STOCK_SHORT_ITEMS} 决定下单失败的提示）。
 * 翻译错一个，界面不报错、只是提示变了 —— 所以表里每个枚举值都必须有去处，
 * {@code switch} 不写 default，新增码时编译期就会漏不过去。
 */
public final class InventoryErrors {

    private static final Logger log = LoggerFactory.getLogger(InventoryErrors.class);

    private InventoryErrors() {
    }

    public static ErrorCode toShop(InventoryError error) {
        return switch (error) {
            case BAD_REQUEST -> ErrorCode.BAD_REQUEST;
            // 服务不认的是商城的系统凭证，不是登录的人；回 10401 的话 App 会把店员登出
            case UNAUTHORIZED -> ErrorCode.INTERNAL_ERROR;
            case FORBIDDEN -> ErrorCode.FORBIDDEN;
            case NOT_FOUND -> ErrorCode.NOT_FOUND;
            case CONFLICT -> ErrorCode.CONFLICT;
            case STOCK_SHORT -> ErrorCode.STOCK_SHORT_ITEMS;
            case COUNT_ALREADY_OPEN -> ErrorCode.COUNT_ALREADY_OPEN;
            // M2 起新增的码只在独立服务入口上出现；内嵌万一碰到，按 HTTP 语义落到最接近的商城码
            case CAPABILITY_DISABLED, SYSTEM_NOT_SERVED -> ErrorCode.FORBIDDEN;
            case NOT_WRITER, IDEMPOTENCY_CONFLICT -> ErrorCode.CONFLICT;
            case PROFILE_INVALID, GATE_REF_MISSING -> ErrorCode.BAD_REQUEST;
            case SERIAL_CONFLICT, DISPATCH_NOT_AVAILABLE, DISPATCH_CHILD_LOCKED, ISSUE_VOID_FORBIDDEN,
                    EVENTS_CURSOR_EXPIRED, COUNT_FROZEN -> ErrorCode.CONFLICT;
            // 库存服务不可用（客户端熔断 / 超时）：拒单而不是放行（Q7）；暂不另设商城码，免得新增三语文案
            case UNAVAILABLE, INTERNAL -> ErrorCode.INTERNAL_ERROR;
            // 执行留存等运行依赖未就绪：内嵌时期就是这个码，切出来后保持不变
            case DEPENDENCY_UNAVAILABLE -> ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE;
        };
    }

    public static BizException toShop(InventoryException e) {
        if (e.error() == InventoryError.UNAUTHORIZED) {
            log.error("库存服务不认商城的系统凭证，请核对 shop.inventory.service.app-key / app-secret");
        }
        BizException translated = BizException.of(toShop(e.error()), e.args());
        translated.initCause(e);
        return translated;
    }
}
