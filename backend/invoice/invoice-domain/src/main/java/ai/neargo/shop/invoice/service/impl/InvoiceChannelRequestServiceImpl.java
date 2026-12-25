package ai.neargo.shop.invoice.service.impl;

import static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.CANCELLED;
import static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.DONE;
import static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.PROCESSING;
import static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.REJECTED;
import static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SUBMITTED;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsRequestQuery;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RequestView;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SubmitRequestCommand;
import ai.neargo.shop.invoice.service.InvoiceChannelRequestService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 发票开通代办（台湾发票 P1 S14）：手写 SQL，与通道账户同库同事务管理器（发票库 = n_service）。
 *
 * <p>同主体同门店同厂商只许一张未完成的单（SUBMITTED / PROCESSING）：由唯一键 {@code uk_ivc_channel_request_open}
 * （生成列 {@code open_slot}，n_service V6）保证。提交前先查一次给出友好的冲突；并发下以唯一键为准，撞键后按幂等键读回。
 * 不用 {@code SELECT ... FOR UPDATE}：门店第一次申请时没有行可锁，两个并发请求互等间隙锁会死锁（评审 CR-02）。
 * 每个动作记统一审计（操作人、动作、单号）；凭据从不经过这里。
 */
@Service
public class InvoiceChannelRequestServiceImpl implements InvoiceChannelRequestService {

    static final String AUDIT_TARGET = "INVOICE_CHANNEL_REQUEST:";
    private static final String OPEN = "('" + SUBMITTED + "','" + PROCESSING + "')";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final InvoiceGatewayPolicy policy;

    /** 发票资格拦截（S8）；单测手工装配时可缺 */
    @Autowired(required = false)
    private InvoiceEligibilityGuard eligibility;
    @Autowired(required = false)
    private ObjectProvider<AuditLogPort> audit;

    public InvoiceChannelRequestServiceImpl(@Qualifier(ModuleDataSources.INVOICE_DATA_SOURCE) DataSource dataSource,
            @Qualifier(ModuleDataSources.INVOICE_TX_MANAGER) PlatformTransactionManager invoiceTx,
            InvoiceGatewayPolicy policy) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.tx = new TransactionTemplate(invoiceTx);
        this.policy = policy;
    }

    @Override
    public RequestView submit(Scope scope, SubmitRequestCommand c) {
        String store = scope.storeNo();
        if (store == null || store.isBlank() || "*".equals(store))
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "REQUEST_STORE_REQUIRED"));
        // 重放：同键回原单（内容不同 = 冲突）
        var replay = byKey(scope.tenantNo(), c.requestNo());
        if (replay.isPresent()) return sameRequest(scope, c, replay.get());
        if (eligibility != null) eligibility.require(scope);
        String regime = policy.defaultRegime();
        policy.requireSelectable(regime, c.channelCode());
        RequestView created;
        try {
            created = tx.execute(status -> {
                var open = openRequest(scope.tenantNo(), scope.entityNo(), c.channelCode());
                // 不直接回 CHANNEL_REQUEST_OPEN：这张未完成单可能就是同键并发的另一次提交，回滚后到下面按键回查
                if (open.isPresent()) throw new OpenRequestFound(open.get());
                String no = number();
                var now = UtcTime.now();
                jdbc.update("""
                        INSERT INTO ivc_channel_request
                          (tenant_no,request_no,entity_no,store_no,regime_code,channel_code,contact_name,contact_phone,
                           note,status,request_key,created_at,created_by,updated_at,updated_by)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, scope.tenantNo(), no, scope.entityNo(), store, regime, c.channelCode(),
                        blankToNull(c.contactName()), blankToNull(c.contactPhone()), blankToNull(c.note()), SUBMITTED,
                        c.requestNo(), now, scope.actorNo(), now, scope.actorNo());
                return require(scope.tenantNo(), no);
            });
        } catch (OpenRequestFound | DuplicateKeyException | PessimisticLockingFailureException race) {
            // 并发：同键 → 回原单（内容不同 = 冲突）；同店同厂商另一张未完成单先插入 → CHANNEL_REQUEST_OPEN
            var same = byKey(scope.tenantNo(), c.requestNo());
            if (same.isPresent()) return sameRequest(scope, c, same.get());
            var open = openRequest(scope.tenantNo(), scope.entityNo(), c.channelCode());
            if (open.isPresent()) throw openConflict(open.get());
            if (race instanceof OpenRequestFound found) throw openConflict(found.open);
            throw race;
        }
        record("SUBMIT", created, scope.actorNo());
        return created;
    }

    /** 本主体这家厂商未完成的代办（S9：按主体，不分门店；唯一键同口径） */
    private Optional<RequestView> openRequest(String tenantNo, String entityNo, String channelCode) {
        return first(jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND entity_no=?"
                + " AND channel_code=? AND status IN " + OPEN + " ORDER BY id LIMIT 1", ROW,
                tenantNo, entityNo, channelCode));
    }

    /** 事务内查到同店同厂商的未完成单：回滚后由 submit 先按幂等键回查，不是同键才报 CHANNEL_REQUEST_OPEN */
    private static final class OpenRequestFound extends RuntimeException {
        final transient RequestView open;

        OpenRequestFound(RequestView open) {
            super(null, null, false, false);
            this.open = open;
        }
    }

    private static BizDetailedException openConflict(RequestView open) {
        return new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", "CHANNEL_REQUEST_OPEN",
                "requestNo", open.requestNo()));
    }

    private static RequestView sameRequest(Scope scope, SubmitRequestCommand c, RequestView r) {
        if (!r.entityNo().equals(scope.entityNo()) || !r.storeNo().equals(scope.storeNo())
                || !r.channelCode().equals(c.channelCode())) throw BizException.of(ErrorCode.CONFLICT);
        return r;
    }

    /** 本主体的代办（S9：同主体各店都看得到进度；{@code storeNo} 是送出门店） */
    @Override
    public List<RequestView> mine(Scope scope) {
        return jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND entity_no=?"
                + " ORDER BY id DESC LIMIT 50", ROW, scope.tenantNo(), scope.entityNo());
    }

    /** 同主体任一门店都能撤回（S9，决策 Q2：一个主体只剩一张进行中的单，限送出门店会卡住别的店） */
    @Override
    public RequestView cancel(Scope scope, String requestNo) {
        var r = require(scope.tenantNo(), requestNo);
        if (!r.entityNo().equals(scope.entityNo())) throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
        if (CANCELLED.equals(r.status())) return r;
        return move(scope, r, Set.of(SUBMITTED), CANCELLED, null, "CANCEL");
    }

    @Override
    public PageData<RequestView> list(String tenantNo, Set<String> entityNos, OpsRequestQuery q) {
        int page = q.page() == null ? 1 : q.page(), size = q.size() == null ? 20 : q.size();
        if (entityNos != null && entityNos.isEmpty()) return PageData.of(List.of(), 0, page, size);
        var where = new StringBuilder(" WHERE tenant_no=?");
        List<Object> args = new ArrayList<>(List.of(tenantNo));
        if (q.status() != null) { where.append(" AND status=?"); args.add(q.status()); }
        if (q.entityNo() != null && !q.entityNo().isBlank()) { where.append(" AND entity_no=?"); args.add(q.entityNo().trim()); }
        if (entityNos != null) {
            where.append(" AND entity_no IN (").append(String.join(",", entityNos.stream().map(e -> "?").toList())).append(")");
            args.addAll(entityNos);
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM ivc_channel_request" + where, Long.class, args.toArray());
        var pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((page - 1) * size);
        // 未完成的排前面（先到先办），其余按时间倒序
        var rows = jdbc.query("SELECT * FROM ivc_channel_request" + where
                + " ORDER BY (status IN " + OPEN + ") DESC, CASE WHEN status IN " + OPEN + " THEN id END ASC, id DESC"
                + " LIMIT ? OFFSET ?", ROW, pageArgs.toArray());
        return PageData.of(rows.stream().map(r -> r.withRelated(relatedStores(tenantNo, r))).toList(), total, page, size);
    }

    /** 同主体同厂商其他代办单的送出门店（O1：运营端合并显示，分页在服务端所以这里补） */
    private List<String> relatedStores(String tenantNo, RequestView r) {
        return jdbc.queryForList("""
                SELECT DISTINCT store_no FROM ivc_channel_request
                 WHERE tenant_no=? AND entity_no=? AND channel_code=? AND request_no<>? AND store_no<>?
                 ORDER BY store_no
                """, String.class, tenantNo, r.entityNo(), r.channelCode(), r.requestNo(), r.storeNo());
    }

    @Override
    public Optional<RequestView> find(String tenantNo, String requestNo) {
        return first(jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND request_no=?", ROW,
                tenantNo, requestNo));
    }

    @Override
    public RequestView claim(Scope scope, String requestNo) {
        var r = requireOwned(scope, requestNo);
        if (PROCESSING.equals(r.status()) && scope.actorNo().equals(r.handlerNo())) return require(scope.tenantNo(), requestNo);
        return move(scope, r, Set.of(SUBMITTED), PROCESSING, null, "CLAIM");
    }

    @Override
    public RequestView reject(Scope scope, String requestNo, String merchantReason) {
        var r = requireOwned(scope, requestNo);
        if (REJECTED.equals(r.status())) return require(scope.tenantNo(), requestNo);
        return move(scope, r, Set.of(SUBMITTED, PROCESSING), REJECTED, merchantReason.trim(), "REJECT");
    }

    @Override
    public RequestView attachAccount(Scope scope, String requestNo, String accountNo) {
        var r = requireOwned(scope, requestNo);
        if (!SUBMITTED.equals(r.status()) && !PROCESSING.equals(r.status())) throw state();
        int n = jdbc.update("UPDATE ivc_channel_request SET account_no=?, status=?, handler_no=COALESCE(handler_no, ?),"
                + " updated_by=?, updated_at=? WHERE id=? AND status IN " + OPEN,
                accountNo, PROCESSING, scope.actorNo(), scope.actorNo(), UtcTime.now(), r.id());
        if (n != 1) throw BizException.of(ErrorCode.CONFLICT);
        var after = require(scope.tenantNo(), requestNo);
        record("ATTACH_ACCOUNT", after, scope.actorNo());
        return after;
    }

    @Override
    public int completeForAccount(Scope scope, String accountNo, String channelCode) {
        var open = jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND entity_no=? AND status IN " + OPEN
                + " AND (account_no=? OR (account_no IS NULL AND channel_code=?))", RAW,
                scope.tenantNo(), scope.entityNo(), accountNo, channelCode);
        int done = 0;
        for (var r : open) {
            if (jdbc.update("UPDATE ivc_channel_request SET status=?, account_no=?, updated_by=?, updated_at=?"
                    + " WHERE id=? AND status IN " + OPEN, DONE, accountNo, scope.actorNo(), UtcTime.now(),
                    r.id()) == 1) {
                done++;
                record("DONE", require(scope.tenantNo(), r.requestNo()), scope.actorNo());
            }
        }
        return done;
    }

    /** 条件更新改状态：只有当前状态在 {@code from} 里才改，并发下抢不到即冲突。 */
    private RequestView move(Scope scope, Row r, Set<String> from, String to, String reason, String action) {
        if (!from.contains(r.status())) throw state();
        String in = String.join(",", from.stream().map(s -> "'" + s + "'").toList());
        int n = PROCESSING.equals(to)
                ? jdbc.update("UPDATE ivc_channel_request SET status=?, handler_no=?, updated_by=?, updated_at=?"
                        + " WHERE id=? AND status IN (" + in + ")", to, scope.actorNo(), scope.actorNo(), UtcTime.now(),
                        r.id())
                : jdbc.update("UPDATE ivc_channel_request SET status=?, reject_reason=COALESCE(?, reject_reason),"
                        + " updated_by=?, updated_at=? WHERE id=? AND status IN (" + in + ")",
                        to, reason, scope.actorNo(), UtcTime.now(), r.id());
        if (n != 1) throw BizException.of(ErrorCode.CONFLICT);
        var after = require(scope.tenantNo(), r.requestNo());
        record(action, after, scope.actorNo());
        return after;
    }

    private RequestView move(Scope scope, RequestView v, Set<String> from, String to, String reason, String action) {
        return move(scope, row(scope.tenantNo(), v.requestNo()), from, to, reason, action);
    }

    /** 运营动作：单必须属于 scope 指定的主体（控制器已按运营数据范围放行）。 */
    private Row requireOwned(Scope scope, String requestNo) {
        var r = row(scope.tenantNo(), requestNo);
        if (!r.entityNo().equals(scope.entityNo())) throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
        return r;
    }

    private Row row(String tenantNo, String requestNo) {
        return first(jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND request_no=?", RAW,
                tenantNo, requestNo)).orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
    }

    private RequestView require(String tenantNo, String requestNo) {
        return find(tenantNo, requestNo).orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
    }

    private Optional<RequestView> byKey(String tenantNo, String key) {
        return first(jdbc.query("SELECT * FROM ivc_channel_request WHERE tenant_no=? AND request_key=?", ROW,
                tenantNo, key));
    }

    private void record(String action, RequestView r, String actor) {
        var port = audit == null ? null : audit.getIfAvailable();
        if (port == null) return;
        port.record("INVOICE_CHANNEL_REQUEST_" + action, AUDIT_TARGET + r.requestNo(),
                "entity=" + r.entityNo() + " store=" + r.storeNo() + " channel=" + r.channelCode() + " status="
                        + r.status() + (r.accountNo() == null ? "" : " account=" + r.accountNo()) + " by=" + actor);
    }

    private static BizException state() { return BizException.of(ErrorCode.INVOICE_STATE_INVALID); }

    /** 编号列 32 位：三位前缀加 29 位随机十六进制（与通道账户同一写法）。 */
    private static String number() {
        return "ICQ" + UUID.randomUUID().toString().replace("-", "").substring(0, 29);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static <T> Optional<T> first(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private record Row(long id, String requestNo, String entityNo, String status, String handlerNo) {}

    private static final RowMapper<Row> RAW = (rs, i) -> new Row(rs.getLong("id"), rs.getString("request_no"),
            rs.getString("entity_no"), rs.getString("status"), rs.getString("handler_no"));

    private static final RowMapper<RequestView> ROW = (rs, i) -> new RequestView(rs.getString("request_no"),
            rs.getString("entity_no"), rs.getString("store_no"), rs.getString("regime_code"),
            rs.getString("channel_code"), rs.getString("contact_name"), rs.getString("contact_phone"),
            rs.getString("note"), rs.getString("status"), rs.getString("account_no"), rs.getString("handler_no"),
            rs.getString("reject_reason"), rs.getString("created_by"), time(rs.getTimestamp("created_at")),
            time(rs.getTimestamp("updated_at")));

    private static LocalDateTime time(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
