package ai.neargo.shop.printing.center.support;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.core.persistence.entity.PrnPrinter;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.PrinterMapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

/**
 * 打印机的投递运行态（当前任务、持有者、租约、受阻原因、顺序号）与管理信息同在 {@code prn_printer} 一行（D4 E2）。
 *
 * <p>锁：投递、回执、人工处置都先锁这一行，顺序固定为 打印机 → 回执 → 任务 → 投递记录。
 * 版本：运行态改动不加 {@code version}（门店改打印机时比的就是它，运行态天天变会让门店总撞版本）；
 * 管理操作改打印机前也先锁这一行，所以不会把别人刚写的运行态盖掉。
 */
public final class PrinterRuntimeRows {
    private PrinterRuntimeRows() {}

    /** 锁住打印机行；不存在返回 null。 */
    public static PrnPrinter lock(PrinterMapper printers, PrintScope scope, String printerNo) {
        return printers.selectOne(
                PrintSupport.<PrnPrinter>owned(scope).eq("printer_no", printerNo).last("FOR UPDATE"));
    }

    /** 只写运行态列，不动 version 与管理列。 */
    public static void saveRuntime(PrinterMapper printers, PrnPrinter p) {
        printers.update(
                null,
                new UpdateWrapper<PrnPrinter>()
                        .eq("id", p.getId())
                        .set("active_job_no", p.getActiveJobNo())
                        .set("active_attempt_no", p.getActiveAttemptNo())
                        .set("lease_owner", p.getLeaseOwner())
                        .set("lease_until", p.getLeaseUntil())
                        .set("blocked_reason", p.getBlockedReason())
                        .set("last_dispatch_at", p.getLastDispatchAt())
                        .set("last_sequence", p.getLastSequence())
                        .set("updated_at", UtcTime.now()));
    }

    /** 本机下一个排队顺序号：锁打印机行后加一（新任务按此排队）。 */
    public static long nextSequence(PrinterMapper printers, PrintScope scope, String printerNo) {
        var p = lock(printers, scope, printerNo);
        PrintSupport.require(p != null, "print.printerMissing");
        long next = (p.getLastSequence() == null ? 0L : p.getLastSequence()) + 1;
        p.setLastSequence(next);
        saveRuntime(printers, p);
        return next;
    }

    /** 放开投递权：清当前任务、持有者、租约与受阻原因。 */
    public static void clearLease(PrnPrinter p) {
        p.setActiveJobNo(null);
        p.setActiveAttemptNo(null);
        p.setLeaseOwner(null);
        p.setLeaseUntil(null);
        p.setBlockedReason(null);
    }
}
