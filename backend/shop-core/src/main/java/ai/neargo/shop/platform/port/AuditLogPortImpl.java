package ai.neargo.shop.platform.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.RequestMetaContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.platform.entity.SysAuditLog;
import ai.neargo.shop.platform.entity.SysAuditRecord;
import ai.neargo.shop.platform.mapper.PlatformMappers.AuditLogMapper;
import ai.neargo.shop.platform.mapper.PlatformMappers.AuditRecordMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import ai.neargo.shop.spi.platform.AuditLogPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * {@link AuditLogPort} 实现：运营审计 {@code sys_audit_log} 的唯一写入方。
 *
 * <p>别的域只认这个接口；运营后台自己的 {@code OpsService#audit} 也转调这里。
 * 审计属于基础能力库，写入集中在这一个类，换库或换成事件流时只改这里。
 *
 * <p><b>业务提交后才写</b>（TDD-基础能力库对齐 1i）：调用方在事务里时，这一行登记到提交之后，
 * 回滚则不写；写失败只记日志，不连累已经提交的业务。基础能力库将来与业务库分开，审计也不会把两个库拉进同一个事务。
 * 操作人、IP 在调用线程上取好再交出去。提交回调里本线程的数据库资源还绑着刚提交的事务，
 * 直接写会并进一个不再提交的事务、静默丢失，所以换到后台线程写（同 {@code AfterCommitNotifications}）。
 * {@code shop.audit.after-commit.wait=true}（测试用）时提交线程等写完再返回。
 *
 * <p><b>表结构两套</b>（TDD-审计按设计表读写）：{@code shop.audit.table-shape=legacy}（默认）读写旧库的
 * {@link SysAuditLog} 列；{@code design} 读写 n_base 与支付共用的设计表（{@link SysAuditRecord}），
 * 本仓库写的行标 {@code source_system='SHOP'}，读也只读这些行。两套之间的换算集中在本类。
 */
@Component
public class AuditLogPortImpl implements AuditLogPort, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AuditLogPortImpl.class);

    public static final String LEGACY = "legacy", DESIGN = "design";
    /** 设计表里本仓库写的行 */
    public static final String SOURCE = "SHOP";
    /** 本仓库的审计对象是不分类型的字符串（如 门店号/支付单号），统一记这个类型，查询走 (tenant,type,no,时间) 索引 */
    public static final String RESOURCE_TYPE = "SHOP_TARGET";
    private static final String TENANT = "MAIN";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final com.fasterxml.jackson.databind.ObjectReader STRICT_JSON =
            JSON.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final AuditLogMapper auditLogs;
    private final AuditRecordMapper records;
    private final boolean design;
    private final boolean waitForWrite;
    private final ExecutorService writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(10_000), r -> {
                Thread t = new Thread(r, "audit-after-commit");
                t.setDaemon(true);
                return t;
            });

    /** 旧表结构（测试与旧库） */
    public AuditLogPortImpl(AuditLogMapper auditLogs, boolean waitForWrite) {
        this(auditLogs, null, LEGACY, waitForWrite);
    }

    @Autowired
    public AuditLogPortImpl(AuditLogMapper auditLogs, AuditRecordMapper records,
                            @Value("${shop.audit.table-shape:legacy}") String shape,
                            @Value("${shop.audit.after-commit.wait:false}") boolean waitForWrite) {
        this.auditLogs = auditLogs;
        this.records = records;
        this.design = design(shape);
        if (this.design && records == null) {
            throw new IllegalStateException("shop.audit.table-shape=design 需要设计表的 Mapper");
        }
        this.waitForWrite = waitForWrite;
    }

    /** 配置值只认 legacy / design，其余拒绝启动 */
    public static boolean design(String shape) {
        String s = shape == null ? "" : shape.trim();
        if (!LEGACY.equals(s) && !DESIGN.equals(s)) {
            throw new IllegalStateException("shop.audit.table-shape=" + shape + " 不认识：只能是 legacy 或 design");
        }
        return DESIGN.equals(s);
    }

    @Override
    public java.util.List<Entry> byTarget(String target, long beforeId, int limit) {
        if (design) {
            return DataScopeContext.executeWithoutScope(() -> records.selectList(Wrappers.<SysAuditRecord>lambdaQuery()
                            .eq(SysAuditRecord::getTenantNo, TENANT)
                            .eq(SysAuditRecord::getResourceType, RESOURCE_TYPE)
                            .eq(SysAuditRecord::getResourceNo, target)
                            .eq(SysAuditRecord::getSourceSystem, SOURCE)
                            .lt(SysAuditRecord::getId, beforeId)
                            .orderByDesc(SysAuditRecord::getId)
                            .last("LIMIT " + PageBounds.size(limit, 500))))
                    .stream().map(AuditLogPortImpl::toLegacy)
                    .map(r -> new Entry(r.getId(), r.getOpAction(), r.getDetail(), r.getAfterJson(),
                            r.getAt() == null ? 0L : r.getAt()))
                    .toList();
        }
        return auditLogs.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers.<SysAuditLog>lambdaQuery()
                        .eq(SysAuditLog::getTarget, target)
                        .lt(SysAuditLog::getId, beforeId)
                        .orderByDesc(SysAuditLog::getId)
                        .last("LIMIT " + PageBounds.size(limit, 500)))
                .stream()
                .map(r -> new Entry(r.getId(), r.getOpAction(), r.getDetail(), r.getAfterJson(),
                        r.getAt() == null ? 0L : r.getAt()))
                .toList();
    }

    @Override
    public PageData<StoreEntry> storePage(StoreQuery q) {
        if (design) {
            var w = Wrappers.<SysAuditRecord>lambdaQuery()
                    .eq(SysAuditRecord::getTenantNo, TENANT)
                    .ge(SysAuditRecord::getOccurredAt, LocalDateTime.ofInstant(q.from(), ZoneOffset.UTC))
                    .lt(SysAuditRecord::getOccurredAt, LocalDateTime.ofInstant(q.to(), ZoneOffset.UTC))
                    .eq(SysAuditRecord::getSourceSystem, SOURCE)
                    .in(SysAuditRecord::getAction, q.actions())
                    .apply(snapshot("after_masked", "entityNo") + " = {0}", q.entityNo())
                    .apply(snapshot("after_masked", "storeNo") + " = {0}", q.storeNo())
                    .and(q.refNo() != null, x -> {
                        x.eq(SysAuditRecord::getResourceNo, q.refNo());
                        q.refKeys().forEach(key -> x.or().apply(snapshot("after_masked", key) + " = {0}", q.refNo()));
                    })
                    .orderByDesc(SysAuditRecord::getOccurredAt).orderByDesc(SysAuditRecord::getId);
            Page<SysAuditRecord> page = DataScopeContext.executeWithoutScope(
                    () -> records.selectPage(Page.of(q.page(), q.size()), w));
            return PageData.of(page.getRecords().stream().map(AuditLogPortImpl::toLegacy)
                    .map(AuditLogPortImpl::storeEntry).toList(), page.getTotal(), page.getCurrent(), page.getSize());
        }
        // 旧表的快照是文本列，可能不是 JSON：先判再取，否则 JSON_EXTRACT 整句报错
        String json = "IF(JSON_VALID(after_json), after_json, NULL)";
        var w = Wrappers.<SysAuditLog>lambdaQuery()
                .ge(SysAuditLog::getAt, q.from().toEpochMilli())
                .lt(SysAuditLog::getAt, q.to().toEpochMilli())
                .in(SysAuditLog::getOpAction, q.actions())
                .apply(snapshot(json, "entityNo") + " = {0}", q.entityNo())
                .apply(snapshot(json, "storeNo") + " = {0}", q.storeNo())
                .and(q.refNo() != null, x -> {
                    x.eq(SysAuditLog::getTarget, q.refNo());
                    q.refKeys().forEach(key -> x.or().apply(snapshot(json, key) + " = {0}", q.refNo()));
                })
                .orderByDesc(SysAuditLog::getAt).orderByDesc(SysAuditLog::getId);
        Page<SysAuditLog> page = DataScopeContext.executeWithoutScope(
                () -> auditLogs.selectPage(Page.of(q.page(), q.size()), w));
        return PageData.of(page.getRecords().stream().map(AuditLogPortImpl::storeEntry).toList(), page.getTotal(),
                page.getCurrent(), page.getSize());
    }

    /** 取快照顶层的一个字段；{@code key} 是代码里的常量，不收外面传进来的。 */
    private static String snapshot(String column, String key) {
        return "JSON_UNQUOTE(JSON_EXTRACT(" + column + ", '$." + key + "'))";
    }

    private static StoreEntry storeEntry(SysAuditLog row) {
        return new StoreEntry(row.getOpAction(), row.getTarget(), row.getDetail(),
                Boolean.TRUE.equals(row.getCritical()), row.getStaffNo(), row.getStaffName(), row.getAfterJson(),
                Instant.ofEpochMilli(row.getAt()));
    }

    @Override
    public void record(String action, String target, String detail) {
        record(action, target, detail, false, null, null);
    }

    @Override
    public void record(String action, String target, String detail, boolean critical) {
        record(action, target, detail, critical, null, null);
    }

    @Override
    public void record(String action, String target, String detail, boolean critical,
                        String beforeJson, String afterJson) {
        LoginUser operator = SecurityUtils.currentUser().orElse(null);
        SysAuditLog row = new SysAuditLog();
        row.setStaffNo(operator == null ? "SYSTEM" : operator.userNo());
        row.setStaffName(operator == null ? "系统" : operator.nickname());
        row.setOpAction(action);
        row.setTarget(target);
        row.setDetail(detail);
        row.setAt(System.currentTimeMillis());
        row.setTenantNo("MAIN");
        row.setCreatedAt(LocalDateTime.now());
        row.setCritical(critical);
        row.setBeforeJson(beforeJson);
        row.setAfterJson(afterJson);
        /*
         * IP/操作端不直接碰 HttpServletRequest —— platform 是领域代码，
         * 不能依赖 web 运行时（ArchitectureTest.domainsMustNotTouchWebRuntime）。
         * 认证过滤器把这两样塞进 RequestMetaContext，这里只读；非请求线程
         * （SYSTEM 触发、后台任务）取不到就是 null，不是 bug。
         */
        RequestMetaContext.Meta meta = RequestMetaContext.current();
        row.setIp(meta == null ? null : meta.ip());
        row.setClientType(meta == null ? null : meta.clientType());
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            write(row);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                submit(row);
            }
        });
    }

    private void submit(SysAuditLog row) {
        try {
            if (waitForWrite) {
                writer.submit(MdcTasks.wrap(() -> write(row))).get(30, TimeUnit.SECONDS);
            } else {
                writer.execute(MdcTasks.wrap(() -> write(row)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // 队列满或等待超时：业务已经提交，审计丢这一条，留日志可追
            log.error("audit.write_dropped action={} target={}", row.getOpAction(), row.getTarget(), e);
        }
    }

    private void write(SysAuditLog row) {
        try {
            if (design) {
                DataScopeContext.executeWithoutScope(() -> records.insert(toDesign(row)));
                return;
            }
            DataScopeContext.executeWithoutScope(() -> auditLogs.insert(row));
        } catch (RuntimeException e) {
            // 审计失败不该让业务失败（AuditLogPort 的约定）；业务此时已提交或本就不在事务里
            log.error("audit.write_failed action={} target={}", row.getOpAction(), row.getTarget(), e);
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        writer.shutdown();
        writer.awaitTermination(5, TimeUnit.SECONDS);
    }

    /** 查询本身留在 platform 域里 —— 别的域只拿到一个数 */
    @Override
    public long countSince(String action, long since) {
        if (design) {
            return DataScopeContext.executeWithoutScope(() -> records.selectCount(Wrappers.<SysAuditRecord>lambdaQuery()
                    .eq(SysAuditRecord::getSourceSystem, SOURCE)
                    .eq(SysAuditRecord::getAction, action)
                    .ge(SysAuditRecord::getOccurredAt, UtcTime.of(since))));
        }
        return auditLogs.selectCount(Wrappers.<SysAuditLog>lambdaQuery()
                .eq(SysAuditLog::getOpAction, action)
                .ge(SysAuditLog::getAt, since));
    }

    /* ── 旧列 ⇄ 设计列（TDD-审计按设计表读写 §1 的对照表）──────────────────────────────── */

    static SysAuditRecord toDesign(SysAuditLog row) {
        SysAuditRecord r = new SysAuditRecord();
        r.setTenantNo(TENANT);
        r.setSourceSystem(SOURCE);
        r.setRecordType("OPERATION");
        r.setResult("SUCCEEDED");   // 只在业务提交后写
        r.setOperatorRef(cut(row.getStaffNo(), 128));
        r.setOperatorName(cut(row.getStaffName(), 64));
        r.setAction(cut(row.getOpAction(), 64));
        r.setResourceType(RESOURCE_TYPE);
        r.setResourceNo(cut(row.getTarget(), 64));
        r.setReason(cut(row.getDetail(), 255));
        r.setOccurredAt(UtcTime.of(row.getAt() == null ? System.currentTimeMillis() : row.getAt()));
        r.setCritical(row.getCritical());
        r.setClientIp(cut(row.getIp(), 64));
        r.setClientType(cut(row.getClientType(), 16));
        r.setBeforeMasked(json(row.getBeforeJson()));
        r.setAfterMasked(json(row.getAfterJson()));
        return r;
    }

    /** 设计表的行按旧结构交给调用方（运营审计列表、按对象查历史） */
    public static SysAuditLog toLegacy(SysAuditRecord r) {
        SysAuditLog row = new SysAuditLog();
        row.setId(r.getId());
        row.setTenantNo(r.getTenantNo());
        row.setStaffNo(r.getOperatorRef());
        row.setStaffName(r.getOperatorName());
        row.setOpAction(r.getAction());
        row.setTarget(r.getResourceNo());
        row.setDetail(r.getReason());
        row.setAt(r.getOccurredAt() == null ? null : r.getOccurredAt().toInstant(ZoneOffset.UTC).toEpochMilli());
        row.setCreatedAt(r.getOccurredAt());
        row.setCritical(r.getCritical());
        row.setIp(r.getClientIp());
        row.setClientType(r.getClientType());
        row.setBeforeJson(r.getBeforeMasked());
        row.setAfterJson(r.getAfterMasked());
        return row;
    }


    /** 列有长度上限：超长截断并记日志（审计宁可短一点也要落下） */
    private static String cut(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        log.warn("audit.value_truncated max={} length={}", max, value.length());
        return value.substring(0, max);
    }

    /** before/after 是 JSON 列：合法 JSON 原样存，否则存成 JSON 字符串 */
    private static String json(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            STRICT_JSON.readTree(value);
            return value;
        } catch (Exception notJson) {
            try {
                return JSON.writeValueAsString(value);
            } catch (Exception e) {
                return null;
            }
        }
    }
}
