package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceActionVO;
import java.util.Arrays;
import java.util.List;

/**
 * 一张发票现在能做哪些操作、不能做的第一个原因（TDD-发票B端接口补齐 §2）。
 *
 * <p>返回给端上的 {@code actions} 与写方法的前置检查用的是这同一份规则：端上看到「能做」，调用就不会因这些规则被拒；
 * 看到「不能做」，调用得到的错误码与原因对应。检查顺序沿用原来各方法里的顺序，所以错误码不变。
 * 写方法里另有并发下的条件更新、折让金额与序号上限，那些不在这里。
 */
final class InvoiceActions {

    enum Action { VOID, ALLOWANCE, REVOKE, REISSUE }

    /**
     * 判定要用的事实。
     *
     * @param periodOpen      本期还在作废期限内（税制 {@code voidable}）
     * @param uploadStatus    开立上传任务的状态；没有任务为空
     * @param revokeSupported 开立时冻结的供应商能注销
     */
    record Facts(String status, long allowedMinor, long totalMinor, String revisedToInvoiceNo, boolean periodOpen,
            String uploadStatus, boolean revokeSupported) {}

    private InvoiceActions() {
    }

    /** 第一个阻断原因；能做返回 null。 */
    static String blocker(Action action, Facts f) {
        return switch (action) {
            case VOID -> voidBlocker(f);
            case ALLOWANCE -> !"ISSUED".equals(f.status()) ? "NOT_ISSUED"
                    : f.allowedMinor() >= f.totalMinor() ? "FULLY_ALLOWED" : null;
            case REVOKE -> {
                String b = voidBlocker(f);
                if (b != null) yield b;
                if (!"SENT".equals(f.uploadStatus())) yield "UPLOAD_NOT_SENT";
                yield f.revokeSupported() ? null : "PROVIDER_UNSUPPORTED";
            }
            case REISSUE -> !"REVOKED".equals(f.status()) ? "NOT_REVOKED"
                    : f.revisedToInvoiceNo() != null ? "ALREADY_REISSUED" : null;
        };
    }

    private static String voidBlocker(Facts f) {
        if (!"ISSUED".equals(f.status())) return "NOT_ISSUED";
        if (f.allowedMinor() > 0) return "HAS_ALLOWANCE";
        return f.periodOpen() ? null : "PERIOD_CLOSED";
    }

    /** 写方法的前置检查：不能做就抛原因对应的错误码。 */
    static void require(Action action, Facts f) {
        String b = blocker(action, f);
        if (b != null) throw BizException.of(errorOf(b));
    }

    static ErrorCode errorOf(String blocker) {
        return switch (blocker) {
            case "PERIOD_CLOSED" -> ErrorCode.INVOICE_VOID_PERIOD_CLOSED;
            case "FULLY_ALLOWED" -> ErrorCode.INVOICE_ALLOWANCE_EXCEEDED;
            default -> ErrorCode.INVOICE_STATE_INVALID;
        };
    }

    static List<InvoiceActionVO> views(Facts f) {
        return Arrays.stream(Action.values()).map(a -> {
            String b = blocker(a, f);
            return new InvoiceActionVO(a.name(), b == null, b);
        }).toList();
    }
}
