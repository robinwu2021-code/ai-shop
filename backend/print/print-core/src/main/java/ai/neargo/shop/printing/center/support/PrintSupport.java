package ai.neargo.shop.printing.center.support;

import ai.neargo.shop.print.api.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import java.time.*;
import java.util.*;

public final class PrintSupport {
    private PrintSupport() {}

    public static int pageNumber(Integer value){int page=value==null?1:value;require(page>=1 && page<=1_000_000,"print.invalidPage");return page;}
    public static int pageSize(Integer value){int size=value==null?20:value;require(size>=1 && size<=100,"print.invalidPageSize");return size;}

    public static String no(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 28);
    }

    public static PrintScope scope(PrintActor a) {
        return new PrintScope(a.tenantNo(), a.entityNo(), a.storeNo());
    }

    public static <T> QueryWrapper<T> scoped(PrintScope s) {
        return new QueryWrapper<T>()
                .eq("tenant_no", s.tenantNo())
                .eq("entity_no", s.entityNo())
                .eq("store_no", s.storeNo());
    }

    public static <T> com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<T> ownedUpdate(
            PrintScope s) {
        return new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<T>()
                .eq("tenant_no", s.tenantNo())
                .eq("entity_no", s.entityNo());
    }

    public static <T> QueryWrapper<T> owned(PrintScope s) {
        return new QueryWrapper<T>().eq("tenant_no", s.tenantNo()).eq("entity_no", s.entityNo());
    }

    /** 打印机（prn_printer，带 {@code @Version}）：管理操作才加版本，运行态列另用条件更新（D4 E2）。 */
    public static ai.neargo.shop.print.core.persistence.entity.PrnPrinter init(ai.neargo.shop.print.core.persistence.entity.PrnPrinter r, PrintScope s) {
        r.setTenantNo(s.tenantNo());
        r.setEntityNo(s.entityNo());
        r.setVersion(0L);
        r.setCreatedAt(now());
        r.setUpdatedAt(now());
        return r;
    }

    public static ai.neargo.shop.print.core.persistence.entity.PrnBatch init(ai.neargo.shop.print.core.persistence.entity.PrnBatch r, PrintScope s) {
        r.setTenantNo(s.tenantNo());
        r.setEntityNo(s.entityNo());
        r.setVersion(0L);
        r.setCreatedAt(now());
        r.setUpdatedAt(now());
        return r;
    }

    public static ai.neargo.shop.print.core.persistence.entity.PrnJob init(ai.neargo.shop.print.core.persistence.entity.PrnJob r, PrintScope s) {
        base(r, s); r.setEntityNo(s.entityNo()); return r;
    }
    public static ai.neargo.shop.print.core.persistence.entity.PrnAttempt init(ai.neargo.shop.print.core.persistence.entity.PrnAttempt r, PrintScope s) {
        base(r, s); r.setEntityNo(s.entityNo()); return r;
    }
    private static void base(ai.neargo.shop.common.BaseEntity r, PrintScope s) {
        r.setTenantNo(s.tenantNo()); r.setVersion(0L); r.setDeleted(0);
        r.setCreatedAt(now()); r.setUpdatedAt(now()); r.setCreatedBy("PRINT_OWNER"); r.setUpdatedBy("PRINT_OWNER");
    }
    public static void revision(ai.neargo.shop.print.core.persistence.entity.PrnJob row, Long expected) {
        require(row != null, "print.notFound");
        expect(row.getVersion(), expected);
    }
    public static void revision(ai.neargo.shop.print.core.persistence.entity.PrnPrinter row, Long expected) {
        require(row != null, "print.notFound");
        expect(row.getVersion(), expected);
    }
    public static void revision(ai.neargo.shop.print.core.persistence.entity.PrnBatch row, Long expected) {
        require(row != null, "print.notFound");
        expect(row.getVersion(), expected);
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    public static void require(boolean valid, String key) {
        if (!valid) throw new PrintFailure(key);
    }

    public static void access(PrintScope scope, PrintActor actor, Set<String> fields) {
        require(scope.equals(scope(actor)), "print.forbidden");
        require(actor.dataScopes().containsAll(fields), "print.fieldForbidden");
    }

    /** 新持久层的打印代理（prn_agent，带 {@code @Version}）。 */
    public static ai.neargo.shop.print.core.persistence.entity.PrnAgent init(
            ai.neargo.shop.print.core.persistence.entity.PrnAgent r, PrintScope s) {
        r.setTenantNo(s.tenantNo());
        r.setEntityNo(s.entityNo());
        r.setVersion(0L);
        r.setCreatedAt(now());
        r.setUpdatedAt(now());
        return r;
    }

    /** 接口带来的 expectedRevision 与行上的乐观锁 version 比对。 */
    public static void revision(ai.neargo.shop.print.core.persistence.entity.PrnAgent row, Long expected) {
        require(row != null, "print.notFound");
        require(expected != null && expected.equals(row.getVersion()), "print.revisionConflict");
    }

    /** 新持久层的打印请求（prn_request，正式与模拟同表，带 {@code @Version}）；类型由调用方定。 */
    public static ai.neargo.shop.print.core.persistence.entity.PrnRequest init(
            ai.neargo.shop.print.core.persistence.entity.PrnRequest r, PrintScope s) {
        r.setTenantNo(s.tenantNo());
        r.setEntityNo(s.entityNo());
        r.setStoreNo(s.storeNo());
        r.setVersion(0L);
        r.setCreatedAt(now());
        r.setUpdatedAt(now());
        return r;
    }

    public static void revision(ai.neargo.shop.print.core.persistence.entity.PrnRequest row, Long expected) {
        require(row != null, "print.notFound");
        expect(row.getVersion(), expected);
    }

    /** 接口带来的 expectedRevision 与行上的乐观锁 version 比对（新持久层各表通用）。 */
    public static void expect(Long version, Long expected) {
        require(expected != null && expected.equals(version), "print.revisionConflict");
    }

    /**
     * 任务状态（D4 E3）：{@code delivery_stage} 记细分阶段，{@code status} 记设计词；两列一起写。
     * PENDING／RETRY_WAIT／STALE → PENDING，DISPATCHING → SENDING，ACCEPTED／PRINTING → SUBMITTED，
     * COMPLETED → PRINTED，FAILED／UNKNOWN／CANCELLED 不变。
     */
    public static void stage(ai.neargo.shop.print.core.persistence.entity.PrnJob job, String stage) {
        job.setDeliveryStage(stage);
        job.setStatus(jobStatus(stage));
    }

    public static String jobStatus(String stage) {
        return switch (stage) {
            case "PENDING", "RETRY_WAIT", "STALE" -> "PENDING";
            case "DISPATCHING" -> "SENDING";
            case "ACCEPTED", "PRINTING" -> "SUBMITTED";
            case "COMPLETED" -> "PRINTED";
            case "FAILED", "UNKNOWN", "CANCELLED" -> stage;
            default -> throw new IllegalArgumentException("print job stage " + stage);
        };
    }

    /** 带 {@code @Version} 的按主键更新：影响行数不是 1 就是被别人抢先改了。 */
    public static void updated(int rows) {
        require(rows == 1, "print.revisionConflict");
    }

    public static PrintOperation succeeded(
            String type, String targetType, String targetNo, FrozenJson result) {
        return new PrintOperation(
                no("PO"),
                type,
                PrintOperationStatus.SUCCEEDED,
                targetType,
                targetNo,
                result,
                null,
                Instant.now(),
                Instant.now());
    }
}
