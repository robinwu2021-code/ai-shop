package ai.neargo.shop.event.outbox.runtime;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.ClaimedDelivery;
import ai.neargo.shop.event.outbox.DeliveryRef;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxStore;
import ai.neargo.shop.event.outbox.PublishReceipt;
import ai.neargo.shop.event.outbox.RetryPolicy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Source-bound SQL adapter. Table names come from the fixed Source enum. */
public final class JdbcOutboxStore implements OutboxStore {
    private static final Set<String> PLATFORM_TABLES =
            Set.of("sys_outbox", "sys_outbox_delivery", "sys_outbox_stream", "sys_outbox_operation");
    public enum Source {
        PLATFORM("sys"), INVENTORY("inv");
        private final String prefix;
        Source(String prefix) { this.prefix = prefix; }
    }

    private final Source source;
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final Map<DataSource, JdbcTemplate> publicationWriters = new IdentityHashMap<>();
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final String events;
    private final String deliveries;
    private final String streams;
    private final String operations;
    private final Map<Object, java.util.SortedSet<String>> heldStreams = new java.util.concurrent.ConcurrentHashMap<>();
    private RetryPolicy retryPolicy = RetryPolicy.defaults();
    public void setRetryPolicy(RetryPolicy policy) { retryPolicy = policy; }

    public JdbcOutboxStore(Source source, DataSource dataSource, PlatformTransactionManager manager, ObjectMapper json) {
        this(source, dataSource, manager, json, "", List.of());
    }

    JdbcOutboxStore(Source source, DataSource dataSource, PlatformTransactionManager manager,
            ObjectMapper json, String catalogPrefix, List<DataSource> publicationSources) {
        OutboxTransactions.register(manager);
        this.source = source;
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        publicationWriters.put(dataSource, jdbc);
        publicationSources.forEach(owner -> publicationWriters.put(owner, new JdbcTemplate(owner)));
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.json = json;
        this.events = catalogPrefix + source.prefix + "_outbox";
        this.deliveries = catalogPrefix + source.prefix + "_outbox_delivery";
        this.streams = catalogPrefix + source.prefix + "_outbox_stream";
        this.operations = catalogPrefix + source.prefix + "_outbox_operation";
    }

    /** Use the current verified business connection for an atomic write to the canonical common tables. */
    public static JdbcOutboxStore platformOnSameMysqlInstance(DataSource platform, DataSource common,
            PlatformTransactionManager manager, ObjectMapper json, List<DataSource> publicationSources) {
        if (!(manager instanceof DataSourceTransactionManager transaction) || transaction.getDataSource() != platform) {
            throw new IllegalStateException("Unified PLATFORM outbox requires the platform JDBC transaction manager");
        }
        try (var platformConnection = platform.getConnection(); var commonConnection = common.getConnection()) {
            var platformDatabase = mysqlDatabase(platformConnection);
            var commonDatabase = mysqlDatabase(commonConnection);
            if (!platformDatabase.server().equals(commonDatabase.server())) {
                throw new IllegalStateException(
                        "Unified PLATFORM outbox requires platform and common on the same MySQL instance");
            }
            String catalog = commonDatabase.catalog();
            String catalogPrefix = "`" + catalog + "`.";
            verifyCommonTables(platformConnection, catalog, catalogPrefix);
            List<DataSource> verifiedOwners = new ArrayList<>();
            for (DataSource owner : publicationSources) {
                if (owner == platform || verifiedOwners.stream().anyMatch(verified -> verified == owner)) {
                    continue;
                }
                if (owner == common) {
                    throw new IllegalStateException("Common outbox connection cannot own a business publication");
                }
                try (var connection = owner.getConnection()) {
                    if (!platformDatabase.server().equals(mysqlDatabase(connection).server())) {
                        throw new IllegalStateException("Outbox business publication requires the same MySQL instance");
                    }
                    verifyCommonTables(connection, catalog, catalogPrefix);
                }
                verifiedOwners.add(owner);
            }
            return new JdbcOutboxStore(Source.PLATFORM, platform, manager, json, catalogPrefix, verifiedOwners);
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot verify MySQL common outbox access (SQLState="
                    + failure.getSQLState() + ")");
        }
    }

    private record MysqlDatabase(UUID server, String catalog) {}

    private static MysqlDatabase mysqlDatabase(Connection connection) throws SQLException {
        var metadata = connection.getMetaData();
        if (!"MySQL".equals(metadata.getDatabaseProductName()) || metadata.getDatabaseMajorVersion() != 9) {
            throw new IllegalStateException("Unified PLATFORM outbox with a separate common catalog requires MySQL 9");
        }
        try (var statement = connection.createStatement();
                var row = statement.executeQuery("SELECT @@server_uuid, DATABASE()")) {
            if (!row.next()) {
                throw new IllegalStateException("Cannot determine MySQL instance and catalog");
            }
            String server = row.getString(1);
            String catalog = row.getString(2);
            if (server == null || server.length() != 36 || catalog == null || !catalog.matches("[a-zA-Z0-9_]{1,64}")) {
                throw new IllegalStateException("Invalid MySQL instance identity or catalog for unified outbox");
            }
            return new MysqlDatabase(UUID.fromString(server), catalog);
        }
    }

    private static void verifyCommonTables(Connection connection, String catalog, String catalogPrefix)
            throws SQLException {
        Set<String> present = new HashSet<>();
        try (var statement = connection.prepareStatement("""
                SELECT TABLE_NAME FROM information_schema.tables
                WHERE TABLE_SCHEMA=? AND TABLE_TYPE='BASE TABLE' AND ENGINE='InnoDB'
                """)) {
            statement.setString(1, catalog);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    present.add(rows.getString(1));
                }
            }
        }
        if (!present.containsAll(PLATFORM_TABLES)) {
            throw new IllegalStateException("Common outbox requires four accessible InnoDB tables");
        }
        try (var statement = connection.createStatement()) {
            for (String table : PLATFORM_TABLES) {
                statement.executeQuery("SELECT 1 FROM " + catalogPrefix + table + " LIMIT 0").close();
            }
        }
    }

    @Override
    public String source() { return source.name(); }

    /** Read-only acknowledgement lookup for a stable business receipt reference. */
    public String statusOf(String aggregateType, String aggregateId, String eventType) {
        var rows = jdbc.queryForList("SELECT status FROM " + events
                + " WHERE aggregate_type=? AND aggregate_id=? AND event_type=? ORDER BY created_at DESC LIMIT 1",
                aggregateType, aggregateId, eventType);
        return rows.isEmpty() ? null : (String) rows.getFirst().get("status");
    }

    /** Caller must already hold an approved business transaction. */
    public PublishReceipt append(OutboxEnvelope event, Map<String, Boolean> targets, boolean archiveOnly) {
        JdbcTemplate writer = publicationWriter();
        String fingerprint = fingerprint(event);
        long sequence = allocateSequence(writer, event.streamKey());
        String state = archiveOnly ? "ARCHIVED" : targets.isEmpty() ? "FAILED" : "PENDING";
        String columns = "event_no,aggregate_type,aggregate_id,event_type,payload,status,retry_count,created_at,"
                + "source_system,source_event_no,schema_version,payload_hash,stream_key,stream_sequence,"
                + "routing_mode,occurred_at,last_error";
        List<Object> values = new ArrayList<>(List.of(event.eventNo(), event.aggregateType(), event.aggregateId(),
                event.eventType(), event.payload(), state, 0, at(Instant.now()), event.sourceSystem(),
                event.sourceEventNo(), event.schemaVersion(), fingerprint, event.streamKey(), sequence,
                archiveOnly ? "ARCHIVE_ONLY" : "DELIVERY", at(event.occurredAt())));
        values.add(!archiveOnly && targets.isEmpty() ? "NO_CONSUMER" : null);
        if (source == Source.INVENTORY) {
            columns += ",owner_id";
            values.add(event.aggregateId());
        }
        writer.update("INSERT INTO " + events + " (" + columns + ") VALUES ("
                + String.join(",", java.util.Collections.nCopies(values.size(), "?")) + ")", values.toArray());
        if (!archiveOnly) {
            targets.forEach((handler, external) -> {
                if (handler == null || handler.isBlank() || handler.length() > 128) {
                    throw new IllegalArgumentException("Invalid handler ID");
                }
                writer.update("INSERT INTO " + deliveries + " (event_no,handler_id,stream_key,stream_sequence,"
                                + "external_workflow,status,created_at) VALUES (?,?,?,?,?,'PENDING',?)",
                        event.eventNo(), handler, event.streamKey(), sequence, external ? 1 : 0, at(Instant.now()));
            });
        }
        return new PublishReceipt(event.eventNo(), true);
    }

    /** Source acknowledgement may be lost; receiving the same source event must return its original local ID. */
    public PublishReceipt accept(OutboxEnvelope event, Map<String, Boolean> targets) {
        String hash = fingerprint(event);
        try {
            return transactions.execute(s -> append(event, targets, false));
        } catch (DuplicateKeyException conflict) {
            var rows = jdbc.queryForList("SELECT event_no,payload_hash FROM " + events
                    + " WHERE source_system=? AND source_event_no=?", event.sourceSystem(), event.sourceEventNo());
            if (rows.isEmpty()) { throw conflict; }
            if (!hash.equals(rows.getFirst().get("payload_hash"))) {
                throw new ai.neargo.shop.event.outbox.OutboxSourceConflictException(conflict);
            }
            return new PublishReceipt((String) rows.getFirst().get("event_no"), false);
        }
    }

    /** 带稳定事件号的写入：同号同内容已在就不再写；同号不同内容报错。须在业务事务里调。 */
    void appendOnce(OutboxEnvelope event, Map<String, Boolean> targets, boolean archiveOnly) {
        if (recorded(event)) { return; }
        try {
            append(event, targets, archiveOnly);
        } catch (DuplicateKeyException concurrent) {
            // 另一个事务刚提交了同号事件；快照读看不到它，要用锁定读
            if (!recorded(publicationWriter(), event, " FOR UPDATE")) { throw concurrent; }
        }
    }

    /** 这个事件号是否已写过（切到统一模式之前的旧格式行也算）；内容不同则报错。 */
    boolean recorded(OutboxEnvelope event) {
        return recorded(publicationWriter(), event, "");
    }

    private boolean recorded(JdbcTemplate db, OutboxEnvelope event, String lock) {
        var same = db.query("SELECT aggregate_type,aggregate_id,event_type,payload FROM " + events
                        + " WHERE event_no=?" + lock,
                (rs, n) -> event.aggregateType().equals(rs.getString("aggregate_type"))
                        && event.aggregateId().equals(rs.getString("aggregate_id"))
                        && event.eventType().equals(rs.getString("event_type"))
                        && canonical(event.payload()).equals(canonical(rs.getString("payload"))),
                event.eventNo());
        if (same.isEmpty()) { return false; }
        if (!same.getFirst()) {
            throw new IllegalStateException("event number replay has different immutable facts: " + event.eventNo());
        }
        return true;
    }

    private Object canonical(String payload) {
        return OutboxFingerprint.canonical(json.readValue(payload, Object.class));
    }

    /** 给没有业务事务的发布方：起一个本来源的独立事务。 */
    <T> T inNewTransaction(java.util.function.Supplier<T> work) {
        return transactions.execute(s -> work.get());
    }

    @Override
    public List<DeliveryRef> findDue(Instant now, int limit) {
        return due(now, limit, null);
    }

    /** A heterogeneous host must filter by its executable handlers before LIMIT, never after fetching. */
    public List<DeliveryRef> findDue(Instant now, int limit, Set<String> localHandlerIds) {
        List<String> owned = handlers(localHandlerIds);
        return owned.isEmpty() ? List.of() : due(now, limit, owned);
    }

    private List<DeliveryRef> due(Instant now, int limit, List<String> owned) {
        var parameters = new ArrayList<Object>();
        parameters.add(at(now));
        if (owned != null) parameters.addAll(owned);
        parameters.add(bounded(limit));
        return jdbc.query("SELECT d.id FROM " + deliveries + " d WHERE d.status='PENDING'"
                        + " AND (d.next_retry_at IS NULL OR d.next_retry_at<=?)"
                        + handlerPredicate("d.", owned) + headPredicate() + " ORDER BY d.id LIMIT ?",
                (rs, n) -> new DeliveryRef(source(), rs.getLong(1)), parameters.toArray());
    }

    private static List<String> handlers(Set<String> ids) {
        if (ids == null || ids.stream().anyMatch(id -> id == null || id.isBlank() || id.length() > 128)) {
            throw new IllegalArgumentException("Local executable handler IDs are required");
        }
        return ids.stream().sorted().toList();
    }
    private static String handlerPredicate(String prefix, List<String> owned) {
        return owned == null ? "" : " AND " + prefix + "handler_id IN ("
                + String.join(",", java.util.Collections.nCopies(owned.size(), "?")) + ")";
    }

    private String headPredicate() {
        return " AND NOT EXISTS (SELECT 1 FROM " + deliveries + " p WHERE p.handler_id=d.handler_id"
                + " AND p.stream_key=d.stream_key AND p.stream_sequence<d.stream_sequence"
                + " AND p.status IN ('PENDING','PROCESSING','FAILED'))";
    }

    @Override
    public Optional<ClaimedDelivery> tryClaim(DeliveryRef ref, String token, Instant now, Duration lease) {
        checkSource(ref);
        if (token == null || token.isBlank() || token.length() > 64 || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("Invalid claim");
        }
        return transactions.execute(s -> {
            var rows = jdbc.queryForList("SELECT d.* FROM " + deliveries
                    + " d WHERE d.id=? AND d.status='PENDING'"
                    + " AND (d.next_retry_at IS NULL OR d.next_retry_at<=?)" + headPredicate() + " FOR UPDATE",
                    ref.id(), at(now));
            if (rows.isEmpty()) { return Optional.empty(); }
            int changed = jdbc.update("UPDATE " + deliveries + " SET status='PROCESSING',claim_token=?,lease_until=?,"
                            + "attempt_count=attempt_count+1,round_attempt_count=round_attempt_count+1,"
                            + "first_attempt_at=COALESCE(first_attempt_at,?),last_attempt_at=?"
                            + " WHERE id=? AND status='PENDING'", token, at(now.plus(lease)), at(now), at(now), ref.id());
            if (changed != 1) { return Optional.empty(); }
            var row = rows.getFirst();
            OutboxEnvelope event = jdbc.queryForObject("SELECT * FROM " + events + " WHERE event_no=?",
                    (rs, n) -> envelope(rs), row.get("event_no"));
            return Optional.of(new ClaimedDelivery(ref, event, (String) row.get("handler_id"), token,
                    ((Number) row.get("attempt_count")).intValue() + 1,
                    ((Number) row.get("round_attempt_count")).intValue() + 1, now.plus(lease)));
        });
    }

    @Override
    public boolean complete(ClaimedDelivery claim, DeliveryResult result, Instant now, RetryPolicy policy) {
        checkSource(claim.ref());
        return Boolean.TRUE.equals(transactions.execute(s -> {
            lockEvent(jdbc, claim.event().eventNo());
            String status = result.kind() == DeliveryResult.Kind.SENT ? "SENT"
                    : result.kind() == DeliveryResult.Kind.WARNING ? "WARNING" : "FAILED";
            Instant retry = null;
            if (result.kind() == DeliveryResult.Kind.RETRYABLE) {
                var delay = policy.retryDelay(claim.roundAttemptCount());
                if (delay.isPresent()) { status = "PENDING"; retry = now.plus(delay.get()); }
            }
            int changed = jdbc.update("UPDATE " + deliveries + " SET status=?,next_retry_at=?,completed_at=?,"
                            + "last_error_code=?,last_error=?,claim_token=NULL,lease_until=NULL"
                            + " WHERE id=? AND status='PROCESSING' AND claim_token=? AND lease_until>?",
                    status, at(retry), "PENDING".equals(status) ? null : at(now), result.errorCode(),
                    truncate(result.detail(), 500), claim.ref().id(), claim.claimToken(), at(now));
            if (changed == 1) { aggregate(jdbc, claim.event().eventNo(), now); }
            return changed == 1;
        }));
    }

    @Override
    public boolean renew(ClaimedDelivery claim, Instant now, Duration lease) {
        checkSource(claim.ref());
        return jdbc.update("UPDATE " + deliveries + " SET lease_until=?"
                        + " WHERE id=? AND status='PROCESSING' AND claim_token=? AND lease_until>?",
                at(now.plus(lease)), claim.ref().id(), claim.claimToken(), at(now)) == 1;
    }

    @Override
    public int recoverExpired(Instant now, int limit) {
        return expired(now, limit, null);
    }

    /** Lease uncertainty is owned by the executable handler's host, including external-workflow failures. */
    public int recoverExpired(Instant now, int limit, Set<String> localHandlerIds) {
        List<String> owned = handlers(localHandlerIds);
        return owned.isEmpty() ? 0 : expired(now, limit, owned);
    }

    private int expired(Instant now, int limit, List<String> owned) {
        var parameters = new ArrayList<Object>();
        parameters.add(at(now));
        if (owned != null) parameters.addAll(owned);
        parameters.add(bounded(limit));
        var rows = jdbc.queryForList("SELECT id,event_no FROM " + deliveries
                + " WHERE status='PROCESSING' AND lease_until<=?" + handlerPredicate("", owned)
                + " ORDER BY id LIMIT ?", parameters.toArray());
        int recovered = 0;
        for (var row : rows) {
            recovered += transactions.execute(s -> {
                lockEvent(jdbc, (String) row.get("event_no"));
                int changed = jdbc.update("UPDATE " + deliveries
                                + " SET status=CASE WHEN external_workflow=1 OR round_attempt_count>=" + retryPolicy.maxAttempts()
                                + " THEN 'FAILED' ELSE 'PENDING' END,"
                                + "last_error_code=CASE WHEN external_workflow=1 THEN 'OUTCOME_UNKNOWN'"
                                + " ELSE 'LEASE_EXPIRED' END,last_error='Lease expired before acknowledgement',"
                                + "next_retry_at=NULL,claim_token=NULL,lease_until=NULL"
                                + " WHERE id=? AND status='PROCESSING' AND lease_until<=?", row.get("id"), at(now));
                if (changed == 1) { aggregate(jdbc, (String) row.get("event_no"), now); }
                return changed;
            });
        }
        return recovered;
    }

    private void lockEvent(JdbcTemplate db, String eventNo) {
        db.queryForObject("SELECT event_no FROM " + events + " WHERE event_no=? FOR UPDATE", String.class, eventNo);
    }

    private void aggregate(JdbcTemplate db, String eventNo, Instant now) {
        var counts = db.queryForList("SELECT status,COUNT(*) AS n FROM " + deliveries
                + " WHERE event_no=? GROUP BY status", eventNo);
        var states = counts.stream().map(r -> (String) r.get("status")).toList();
        String state = states.contains("FAILED") ? "FAILED"
                : states.contains("PENDING") || states.contains("PROCESSING") ? "PENDING"
                : states.contains("WARNING") ? "WARNING" : states.contains("SKIPPED") ? "SKIPPED" : "SENT";
        Integer attempts = db.queryForObject("SELECT COALESCE(MAX(attempt_count),0) FROM " + deliveries
                + " WHERE event_no=?", Integer.class, eventNo);
        db.update("UPDATE " + events + " SET status=?,retry_count=?,sent_at=?,next_retry_at=NULL WHERE event_no=?",
                state, attempts, "SENT".equals(state) ? at(now) : null, eventNo);
    }

    /** Audited source-local operation. Replaying a successful consumer is deliberately forbidden. */
    public void operate(String requestId, String eventNo, String handlerId, String actor, String reason,
                        boolean skip, Instant now) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 64 || actor == null
                || actor.isBlank() || actor.length() > 64 || reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("Operation requires bounded request ID, actor and reason");
        }
        transactions.executeWithoutResult(s -> operateInTransaction(jdbc,requestId,eventNo,handlerId,actor,reason,skip,now));
    }

    private void operateInTransaction(JdbcTemplate db, String requestId, String eventNo, String handlerId,
                                      String actor, String reason, boolean skip, Instant now) {
        // Locking the event serializes retries of this operation and aggregate updates.
        lockEvent(db, eventNo);
        var prior = db.queryForList("SELECT * FROM " + operations + " WHERE request_id=?", requestId);
        if (!prior.isEmpty()) {
            var p = prior.getFirst();
            if (!eventNo.equals(p.get("event_no")) || !handlerId.equals(p.get("handler_id"))
                    || !(skip ? "SKIP" : "REPLAY").equals(p.get("operation"))
                    || !actor.equals(p.get("actor")) || !reason.equals(p.get("reason"))) {
                throw new IllegalStateException("OPERATION_REQUEST_CONFLICT");
            }
            return;
        }
        var before = db.queryForList("SELECT * FROM " + deliveries
                + " WHERE event_no=? AND handler_id=? AND status='FAILED' FOR UPDATE", eventNo, handlerId);
        if (before.size() != 1) { throw new IllegalStateException("Only FAILED deliveries can be replayed or skipped"); }
        var snapshot = before.getFirst();
        int changed = db.update("UPDATE " + deliveries + " SET status=?,round_attempt_count=0,"
                        + "replay_count=replay_count+1,last_replayed_at=?,next_retry_at=NULL,"
                        + "claim_token=NULL,lease_until=NULL,completed_at=?"
                        + " WHERE event_no=? AND handler_id=? AND status='FAILED'",
                skip ? "SKIPPED" : "PENDING", at(now), skip ? at(now) : null, eventNo, handlerId);
        if (changed != 1) { throw new IllegalStateException("Only FAILED deliveries can be replayed or skipped"); }
        db.update("INSERT INTO " + operations + " (request_id,event_no,handler_id,operation,actor,reason,"
                        + "before_status,after_status,created_at,original_error_code,original_error,original_attempt_count,"
                        + "original_round_attempt_count,original_last_attempt_at,original_next_retry_at)"
                        + " VALUES (?,?,?,?,?,?,'FAILED',?,?,?,?,?,?,?,?)",
                requestId, eventNo, handlerId, skip ? "SKIP" : "REPLAY", actor, reason,
                skip ? "SKIPPED" : "PENDING", at(now), snapshot.get("last_error_code"), snapshot.get("last_error"),
                snapshot.get("attempt_count"), snapshot.get("round_attempt_count"), snapshot.get("last_attempt_at"),
                snapshot.get("next_retry_at"));
        aggregate(db, eventNo, now);
    }

    /** A replacement intent must not remain blocked behind an obsolete FAILED head. */
    public void supersedeFailed(String aggregateType, String aggregateId, java.util.Set<String> handlerIds,
                                String actor, String reason, Instant now) {
        JdbcTemplate db = publicationWriter();
        if (handlerIds.isEmpty()) { return; }
        if (actor == null || actor.isBlank() || actor.length() > 64 || reason == null
                || reason.isBlank() || reason.length() > 500) { throw new IllegalArgumentException("Audit identity required"); }
        var args = new ArrayList<Object>();
        args.add(aggregateType); args.add(aggregateId); args.addAll(new java.util.TreeSet<>(handlerIds));
        var rows = db.queryForList("SELECT d.event_no,d.handler_id FROM " + deliveries + " d JOIN " + events
                + " e ON e.event_no=d.event_no WHERE e.aggregate_type=? AND e.aggregate_id=?"
                + " AND d.status='FAILED' AND d.handler_id IN ("
                + String.join(",", java.util.Collections.nCopies(handlerIds.size(), "?")) + ") ORDER BY d.id", args.toArray());
        for (var row : rows) {
            operateInTransaction(db, java.util.UUID.randomUUID().toString(), (String) row.get("event_no"),
                    (String) row.get("handler_id"), actor, reason, true, now);
        }
    }

    /** Diagnostic results contain identities and progress, never event payloads. */
    public List<Map<String, Object>> diagnostics(int limit) {
        return jdbc.queryForList("SELECT event_no,handler_id,stream_key,stream_sequence,status,attempt_count,"
                + "round_attempt_count,replay_count,next_retry_at,lease_until,last_attempt_at,last_error_code,last_error"
                + " FROM " + deliveries + " ORDER BY last_attempt_at DESC,id DESC LIMIT ?", bounded(limit));
    }

    public Map<String, Long> counts() {
        Map<String, Long> result = new TreeMap<>();
        jdbc.query("SELECT status,COUNT(*) AS n FROM " + deliveries + " GROUP BY status", rs -> {
            result.put(rs.getString("status"), rs.getLong("n"));
        });
        return result;
    }

    /** Review-only legacy manifest: payloads stay in the database; checksum detects later changes. */
    public record LegacyRecord(String eventNo, String eventType, String aggregateType,
                               String aggregateId, String checksum, Instant createdAt) { }
    public record LegacyDecision(LegacyRecord record, String streamKey, Map<String, String> handlerStates,
                                 Map<String, Boolean> externalTargets, String evidence) { }

    public List<LegacyRecord> inspectLegacy(int limit) {
        return jdbc.query("SELECT * FROM " + events
                + " WHERE source_system IS NULL AND status IN ('PENDING','FAILED') ORDER BY id LIMIT ?",
                (rs, n) -> legacyRecord(rs), bounded(limit));
    }

    public long unadoptedCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + events
                + " WHERE source_system IS NULL AND status IN ('PENDING','FAILED')", Long.class);
    }

    /** Offline, all-or-nothing adoption refuses mixed new/legacy sources and incomplete review manifests. */
    public int adoptLegacy(List<LegacyDecision> manifest, boolean offlineConfirmed, Instant now) {
        if (!offlineConfirmed) { throw new IllegalStateException("Offline confirmation required"); }
        if (manifest.size() > 500) { throw new IllegalArgumentException("Offline batch exceeds review limit"); }
        return transactions.execute(s -> {
            Long newRows = jdbc.queryForObject("SELECT COUNT(*) FROM " + events
                    + " WHERE source_system IS NOT NULL", Long.class);
            if (newRows != 0) { throw new IllegalStateException("Source already contains unified events"); }
            var records = jdbc.query("SELECT * FROM " + events
                            + " WHERE source_system IS NULL AND status IN ('PENDING','FAILED') ORDER BY id FOR UPDATE",
                    (rs, n) -> legacyRecord(rs));
            if (records.size() != manifest.size()) { throw new IllegalStateException("Incomplete legacy manifest"); }
            Map<String, LegacyDecision> decisions = new TreeMap<>();
            for (var d : manifest) {
                if (decisions.put(d.record().eventNo(), d) != null || d.evidence() == null || d.evidence().isBlank()
                        || d.evidence().length() > 500 || !d.handlerStates().keySet().equals(d.externalTargets().keySet())
                        || d.handlerStates().isEmpty()) {
                    throw new IllegalArgumentException("Incomplete or duplicate adoption decision");
                }
            }
            reserveStreams(jdbc, manifest.stream().map(LegacyDecision::streamKey).toList());
            for (var record : records) {
                LegacyDecision d = decisions.get(record.eventNo());
                if (d == null || !d.record().equals(record)) { throw new IllegalStateException("Legacy event changed"); }
                String payload = jdbc.queryForObject("SELECT payload FROM " + events + " WHERE event_no=?",
                        String.class, record.eventNo());
                OutboxEnvelope event = new OutboxEnvelope(record.eventNo(), source(), record.eventNo(),
                        record.aggregateType(), record.aggregateId(), record.eventType(), 1,
                        d.streamKey(), 0, payload, record.createdAt());
                long sequence = allocateSequence(jdbc, d.streamKey());
                Integer oldRetries = jdbc.queryForObject("SELECT retry_count FROM " + events + " WHERE event_no=?",
                        Integer.class, record.eventNo());
                jdbc.update("UPDATE " + events + " SET source_system=?,source_event_no=?,schema_version=1,"
                                + "payload_hash=?,stream_key=?,stream_sequence=?,routing_mode='DELIVERY',"
                                + "occurred_at=?,aggregate_type=?,aggregate_id=? WHERE event_no=?",
                        source(), record.eventNo(), fingerprint(event), d.streamKey(), sequence,
                        at(record.createdAt()), record.aggregateType(), record.aggregateId(), record.eventNo());
                for (var target : d.handlerStates().entrySet()) {
                    String state = target.getValue();
                    if (!List.of("SENT","PENDING","FAILED","OUTCOME_UNKNOWN").contains(state)
                            || target.getKey().isBlank() || target.getKey().length() > 128) {
                        throw new IllegalArgumentException("Invalid reviewed consumer state");
                    }
                    jdbc.update("INSERT INTO " + deliveries
                                    + " (event_no,handler_id,stream_key,stream_sequence,external_workflow,status,"
                                    + "attempt_count,last_error_code,completed_at,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                            record.eventNo(), target.getKey(), d.streamKey(), sequence,
                            d.externalTargets().get(target.getKey()) ? 1 : 0,
                            "OUTCOME_UNKNOWN".equals(state) ? "FAILED" : state, oldRetries == null ? 0 : oldRetries,
                            "OUTCOME_UNKNOWN".equals(state) ? state : null,
                            "SENT".equals(state) ? at(now) : null, at(now));
                }
                aggregate(jdbc, record.eventNo(), now);
                String after = jdbc.queryForObject("SELECT status FROM " + events + " WHERE event_no=?",
                        String.class, record.eventNo());
                jdbc.update("INSERT INTO " + operations
                                + " (request_id,event_no,handler_id,operation,actor,reason,before_status,after_status,created_at)"
                                + " VALUES (?,?,?,'ADOPT','MIGRATION',?,'LEGACY',?,?)",
                        Digests.sha256Hex("ADOPT:" + record.eventNo()), record.eventNo(), "*", d.evidence(), after, at(now));
            }
            return records.size();
        });
    }

    private LegacyRecord legacyRecord(ResultSet rs) throws SQLException {
        String type = rs.getString("aggregate_type");
        String aggregate = rs.getString("aggregate_id");
        if (source == Source.INVENTORY) {
            if (type == null) { type = "INVENTORY"; }
            if (aggregate == null) { aggregate = rs.getString("owner_id"); }
        }
        Instant created = rs.getTimestamp("created_at").toInstant();
        String eventType = rs.getString("event_type");
        String checksum = OutboxFingerprint.legacyChecksum(json, type, aggregate, eventType,
                rs.getString("payload"), created);
        return new LegacyRecord(rs.getString("event_no"), eventType, type, aggregate, checksum, created);
    }

    /** Every multi-stream transaction reserves the complete sorted set before writing any event. */
    public void reserveStreams(Collection<String> keys) {
        reserveStreams(publicationWriter(), keys);
    }

    private void reserveStreams(JdbcTemplate writer, Collection<String> keys) {
        Object transaction = OutboxTransactions.currentIdentity();
        var held = heldStreams.computeIfAbsent(transaction, ignored -> {
            TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
                @Override public void afterCompletion(int status) { heldStreams.remove(transaction); }
            });
            return new java.util.TreeSet<>();
        });
        for (String key : new java.util.TreeSet<>(keys)) {
            if (held.contains(key)) { continue; }
            if (!held.isEmpty() && key.compareTo(held.last()) < 0) {
                throw new IllegalStateException("Outbox stream lock order requires sorted reservation");
            }
            lockStream(writer, key);
            held.add(key);
        }
    }

    /**
     * 拿这条流的独占锁，没有就建。已有的只锁那一行：拿插入去撞它，会先留共享锁，或连带锁住别人要插的间隙，
     * 两个事务就互等。反过来也不能一上来就 FOR UPDATE：查不到时留的间隙锁，会让同时建流的两边互等。
     */
    private void lockStream(JdbcTemplate writer, String key) {
        boolean exists = !writer.queryForList("SELECT 1 FROM " + streams + " WHERE stream_key=?", Integer.class, key)
                .isEmpty();
        if (exists) {
            writer.queryForObject("SELECT next_sequence FROM " + streams + " WHERE stream_key=? FOR UPDATE",
                    Long.class, key);
            return;
        }
        // 别人刚好先建了：等他提交，再直接拿独占锁
        writer.update("INSERT INTO " + streams + " (stream_key,next_sequence) VALUES (?,1)"
                + " ON DUPLICATE KEY UPDATE next_sequence=next_sequence", key);
    }

    private long allocateSequence(JdbcTemplate writer, String streamKey) {
        reserveStreams(writer, List.of(streamKey));
        Long sequence = writer.queryForObject("SELECT next_sequence FROM " + streams
                + " WHERE stream_key=? FOR UPDATE", Long.class, streamKey);
        writer.update("UPDATE " + streams + " SET next_sequence=next_sequence+1 WHERE stream_key=?", streamKey);
        return sequence;
    }

    /** Health is derived from consumer progress; source event SENT is not external channel delivery. */
    public Map<String, Object> health(Instant now) {
        Map<String, Object> result = new TreeMap<>();
        var statusCounts = counts();
        result.put("processing", statusCounts.getOrDefault("PROCESSING", 0L));
        result.put("failed", statusCounts.getOrDefault("FAILED", 0L));
        result.put("warning", statusCounts.getOrDefault("WARNING", 0L));
        result.put("due", jdbc.queryForObject("SELECT COUNT(*) FROM " + deliveries
                + " d WHERE d.status='PENDING' AND (d.next_retry_at IS NULL OR d.next_retry_at<=?)"
                + headPredicate(), Long.class, at(now)));
        result.put("retrying", jdbc.queryForObject("SELECT COUNT(*) FROM " + deliveries
                + " WHERE status='PENDING' AND round_attempt_count>0", Long.class));
        result.put("unknown", jdbc.queryForObject("SELECT COUNT(*) FROM " + deliveries
                + " WHERE status='FAILED' AND last_error_code='OUTCOME_UNKNOWN'", Long.class));
        Long pending = statusCounts.getOrDefault("PENDING", 0L);
        Long runnable = jdbc.queryForObject("SELECT COUNT(*) FROM " + deliveries
                + " d WHERE d.status='PENDING'" + headPredicate(), Long.class);
        result.put("blocked", pending - runnable);
        result.put("oldestDueAt", jdbc.queryForObject("SELECT MIN(d.created_at) FROM " + deliveries
                + " d WHERE d.status='PENDING' AND (d.next_retry_at IS NULL OR d.next_retry_at<=?)"
                + headPredicate(), Timestamp.class, at(now)));
        result.put("lastSuccessAt", jdbc.queryForObject("SELECT MAX(completed_at) FROM " + deliveries
                + " WHERE status='SENT'", Timestamp.class));
        result.put("recentDeliveries", diagnostics(20));
        result.put("unadopted", unadoptedCount());
        result.put("unrouted", jdbc.queryForObject("SELECT COUNT(*) FROM " + events
                + " WHERE source_system IS NOT NULL AND status='FAILED' AND last_error='NO_CONSUMER'", Long.class));
        return result;
    }

    /** Reject an unrelated active transaction: synchronization alone does not establish atomicity. */
    public void requireSourceTransaction() {
        publicationWriter();
    }

    private JdbcTemplate publicationWriter() {
        for (var writer : publicationWriters.entrySet()) {
            DataSource owner = writer.getKey();
            if (OutboxTransactions.owns(owner)) {
                requireOwnedTransaction(owner);
                return writer.getValue();
            }
        }
        throw new IllegalStateException("Outbox publication requires source transaction: " + source());
    }

    private void requireOwnedTransaction(DataSource owner) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !OutboxTransactions.owns(owner)
                || !TransactionSynchronizationManager.hasResource(owner)) {
            throw new IllegalStateException("Outbox publication requires source transaction: " + source());
        }
        var holder = (ConnectionHolder) TransactionSynchronizationManager.getResource(owner);
        try {
            if (holder == null || holder.getConnection().getAutoCommit()) {
                throw new IllegalStateException("Outbox source connection is not transactional");
            }
        } catch (SQLException ex) { throw new IllegalStateException("Cannot verify source transaction", ex); }
    }

    private String fingerprint(OutboxEnvelope e) {
        return OutboxFingerprint.fingerprint(json, e);
    }

    private OutboxEnvelope envelope(ResultSet rs) throws SQLException {
        return new OutboxEnvelope(rs.getString("event_no"), rs.getString("source_system"),
                rs.getString("source_event_no"), rs.getString("aggregate_type"), rs.getString("aggregate_id"),
                rs.getString("event_type"), rs.getInt("schema_version"), rs.getString("stream_key"),
                rs.getLong("stream_sequence"), rs.getString("payload"), rs.getTimestamp("occurred_at").toInstant());
    }
    private void checkSource(DeliveryRef ref) {
        if (!source().equals(ref.source())) { throw new IllegalArgumentException("Wrong delivery source"); }
    }
    private static int bounded(int limit) { return Math.max(1, Math.min(limit, 1000)); }
    private static Timestamp at(Instant instant) { return instant == null ? null : Timestamp.from(instant); }
    private static String truncate(String s, int max) { return s == null ? null : s.substring(0, Math.min(max, s.length())); }
}
