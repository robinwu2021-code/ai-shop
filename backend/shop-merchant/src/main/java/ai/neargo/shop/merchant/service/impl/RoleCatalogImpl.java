package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.merchant.service.RoleCatalog;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Serializes changes and adoption on one template row. Published revisions are immutable. */
@Service
@Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
public class RoleCatalogImpl implements RoleCatalog {
    private final JdbcTemplate db;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = " WHERE tenant_no='MAIN' AND template_code=?";
    private static final String LOCAL = "SELECT COUNT(*) FROM mch_role_local WHERE tenant_no='MAIN' AND entity_no=?";

    public RoleCatalogImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate db) {
        this.db = db;
    }

    private record Header(String code, String state, String audience, int live, int draft, long version) {}

    private List<Header> headers(String suffix, Object... args) {
        return db.query("SELECT template_code,availability,audience,published_rev,draft_rev,lock_version"
                + " FROM mch_role_template WHERE tenant_no='MAIN' " + suffix, (rs, i) ->
                new Header(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.getInt(5), rs.getLong(6)), args);
    }

    private Header lock(String code) {
        return headers("AND template_code=? FOR UPDATE", code).stream().filter(h -> h.code().equals(code))
                .findFirst().orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    private static void check(boolean ok) {
        if (!ok) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void version(boolean ok) {
        if (!ok) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static void validate(List<String> codes) {
        check(codes != null && !codes.isEmpty() && codes.size() <= 200
                && codes.stream().allMatch(c -> c != null && BizPerms.assignableCodes().contains(c)));
    }

    private static String clean(String name) {
        check(name != null && !name.isBlank() && name.strip().length() <= 16
                && !Set.of("店主", "老板", "老闆", "OWNER").contains(name.strip().toUpperCase(java.util.Locale.ROOT)));
        return name.strip();
    }

    private List<String> points(String code, int rev) {
        if (rev == 0) return List.of();
        return db.queryForList("SELECT perm_code FROM mch_role_template_point" + KEY
                + " AND rev=? ORDER BY perm_code", String.class, code, rev);
    }

    private List<String> scope(String code) {
        return db.queryForList("SELECT entity_no FROM mch_role_template_scope" + KEY, String.class, code);
    }

    @Override
    public List<Event> audit(String code) {
        return db.query("SELECT actor_no,action_code,reason,created_at FROM mch_role_change_log"
                + " WHERE tenant_no='MAIN' AND entity_no='*' AND target_code=? ORDER BY created_at DESC LIMIT 100",
                (rs, i) -> new Event(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)), code);
    }

    private Template view(Header h, int rev, String entity) {
        String name = db.queryForObject("SELECT display_name FROM mch_role_template_rev" + KEY
                + " AND rev=?", String.class, h.code(), rev);
        boolean ops = entity == null;
        String adopted = ops ? null : db.queryForObject("SELECT MAX(role_code) FROM mch_role" + KEY
                + " AND entity_no=? AND deleted=0", String.class, h.code(), entity);
        int count = ops ? db.queryForObject("SELECT COUNT(DISTINCT NULLIF(entity_no,'@SYSTEM')) FROM mch_role" + KEY
                + " AND deleted=0", Integer.class, h.code()) : 0;
        return new Template(h.code(), name, rev, points(h.code(), rev), h.state(), ops ? h.audience() : "",
                ops ? scope(h.code()) : List.of(), ops ? h.version() : 0, rev == h.draft(), adopted, count,
                ops ? points(h.code(), h.live()) : List.of(), metadata(h.code(), rev));
    }

    private Meta metadata(String code, int rev) {
        return db.queryForObject("SELECT t.category,t.sort_no,r.description,r.applicability"
                + " FROM mch_role_template_rev r JOIN mch_role_template t USING(tenant_no,template_code)"
                + " WHERE r.tenant_no='MAIN' AND r.template_code=? AND r.rev=?", (rs, i) -> {
            var json = JSON.readTree(rs.getString(4));
            return new Meta(json.path("category").asString(rs.getString(1)), json.path("sortNo").asInt(rs.getInt(2)),
                    rs.getString(3), json.path("industry").asString(""), json.path("tier").asString(""));
        }, code, rev);
    }

    @Override
    public List<Template> inventory() {
        return headers("ORDER BY sort_no,template_code").stream()
                .map(h -> view(h, Math.max(h.live(), h.draft()), null)).toList();
    }

    @Override
    public List<Template> history(String code) {
        Header h = lock(code);
        return db.queryForList("SELECT rev FROM mch_role_template_rev" + KEY + " ORDER BY rev DESC",
                Integer.class, code).stream().map(r -> view(h, r, null)).toList();
    }

    private boolean visible(Header h, String entity) {
        return h.state().equals("OPEN") && h.live() > 0
                && (h.audience().equals("ALL") || scope(h.code()).contains(entity));
    }

    @Override
    public List<Template> available(Policy policy, String entity) {
        if (db.queryForObject(LOCAL, Integer.class, entity) == 0) return List.of();
        return headers("AND availability='OPEN' ORDER BY sort_no,template_code").stream()
                .filter(h -> visible(h, entity)).map(h -> view(h, h.live(), entity))
                .filter(t -> policy.accepts(t.meta(), t.points())).toList();
    }

    @Override
    public Set<String> assignableRoles(Policy policy, String entity) {
        Set<String> codes = new TreeSet<>();
        for (Template t : available(policy, entity)) codes.add(t.templateCode());
        Set<String> result = new TreeSet<>();
        db.query("SELECT role_code,template_code FROM mch_role WHERE tenant_no='MAIN'"
                + " AND entity_no='@SYSTEM' AND builtin=1 AND deleted=0", rs -> {
            if (codes.contains(rs.getString(2))) result.add(rs.getString(1));
        });
        return result;
    }

    @Override
    public void requireAssignable(Policy policy, String entity, String role) {
        var codes = db.queryForList("SELECT template_code FROM mch_role WHERE tenant_no='MAIN'"
                + " AND entity_no='@SYSTEM' AND role_code=? AND builtin=1 AND deleted=0", String.class, role);
        if (codes.size() != 1) throw BizException.of(ErrorCode.FORBIDDEN);
        Header h = lock(codes.getFirst());
        if (!visible(h, entity) || !policy.accepts(metadata(h.code(), h.live()), points(h.code(), h.live()))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }

    private void record(String reason, String actor, String code, String action, Object before, Object after) {
        log(reason, "*", actor, code, action, UUID.randomUUID().toString(), "", before, after);
    }

    private void log(String reason, String entity, String actor, String target, String action, String request,
                     String hash, Object before, Object after) {
        db.update("INSERT INTO mch_role_change_log(tenant_no,entity_no,request_no,actor_no,action_code,"
                + "target_code,request_hash,before_data,after_data,reason) VALUES ('MAIN',?,?,?,?,?,?,?,?,?)",
                entity, request, actor, action, target, hash, JSON.writeValueAsString(before),
                JSON.writeValueAsString(after), reason);
    }

    @Override
    public void draft(Meta meta, String reason, String actor, String code, String name, List<String> codes, long expected) {
        check(code != null && code.matches("[A-Z][A-Z0-9_]{1,31}") && !"OWNER".equals(code));
        validate(codes);
        check(meta != null && meta.category() != null && meta.category().matches("[A-Z0-9_]{1,24}")
                && meta.sortNo() >= 0 && meta.sortNo() <= 99999
                && meta.description() != null && meta.description().length() <= 255
                && meta.industry() != null && meta.industry().matches("[A-Za-z0-9_-]{0,64}")
                && meta.tier() != null && meta.tier().matches("[A-Za-z0-9_-]{0,32}"));
        String label = clean(name);
        if (expected == 0 && headers("AND template_code=?", code).isEmpty()) {
            db.update("INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,"
                    + "audience,updated_by) VALUES('MAIN',?,'BUSINESS',200,'CLOSED','ALL',?)", code, actor);
        }
        Header h = lock(code);
        version(h.version() == expected && !h.state().equals("ARCHIVED"));
        int rev = h.live() + 1;
        Template previous = h.draft() == 0 ? null : view(h, h.draft(), null);
        if (previous != null) {
            db.update("DELETE FROM mch_role_template_point" + KEY + " AND rev=?", code, rev);
            db.update("DELETE FROM mch_role_template_rev" + KEY + " AND rev=? AND published_at IS NULL", code, rev);
        }
        db.update("INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,"
                + "applicability,created_by) VALUES ('MAIN',?,?,?,?,?,?)", code, rev, label,
                meta.description(), JSON.writeValueAsString(meta), actor);
        for (String p : Set.copyOf(codes)) {
            db.update("INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)"
                    + " VALUES ('MAIN',?,?,?)", code, rev, p);
        }
        db.update("UPDATE mch_role_template SET draft_rev=?,lock_version=lock_version+1,updated_by=?" + KEY,
                rev, actor, code);
        record(reason, actor, code, "DRAFT", previous, view(lock(code), rev, null));
    }

    @Override
    public void publish(String reason, String actor, String code, long expected) {
        Header h = lock(code);
        version(h.version() == expected && h.draft() > 0 && !h.state().equals("ARCHIVED"));
        validate(points(code, h.draft()));
        version(db.update("UPDATE mch_role_template_rev SET published_at=CURRENT_TIMESTAMP" + KEY
                + " AND rev=? AND published_at IS NULL", code, h.draft()) == 1);
        Meta meta = metadata(code, h.draft());
        db.update("UPDATE mch_role_template SET category=?,sort_no=?,published_rev=draft_rev,draft_rev=NULL,"
                + "lock_version=lock_version+1,updated_by=?" + KEY, meta.category(), meta.sortNo(), actor, code);
        record(reason, actor, code, "PUBLISH", h, lock(code));
    }

    @Override
    public void availability(String reason, String actor, String code, String state, String audience,
                             List<String> entities, long expected) {
        Header h = lock(code);
        version(h.version() == expected);
        check(Set.of("OPEN", "CLOSED", "ARCHIVED").contains(state) && Set.of("ALL","ALLOWLIST").contains(audience));
        check(!h.state().equals("ARCHIVED") || state.equals("CLOSED"));
        if (state.equals("OPEN")) validate(points(code, h.live()));
        List<String> targets = "ALL".equals(audience) ? List.of() : entities;
        check(targets != null && targets.stream().allMatch(e -> e != null && e.matches("[a-zA-Z0-9_-]{1,32}")));
        Template before = view(h, Math.max(h.live(), h.draft()), null);
        db.update("DELETE FROM mch_role_template_scope" + KEY, code);
        for (String entity : Set.copyOf(targets)) {
            db.update("INSERT INTO mch_role_template_scope(tenant_no,template_code,entity_no) VALUES ('MAIN',?,?)",
                    code, entity);
        }
        db.update("UPDATE mch_role_template SET availability=?,audience=?,lock_version=lock_version+1,"
                + "updated_by=?" + KEY, state, audience, actor, code);
        record(reason, actor, code, "SCOPE", before, view(lock(code), before.rev(), null));
    }

    private static String fingerprint(String code, int rev, String name) {
        try {
            byte[] bytes = (code + "/" + rev + "/" + JSON.writeValueAsString(name)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Override
    public String adopt(Policy policy, String entity, String actor, String code, int rev, String name, String request) {
        check(request != null && !request.isBlank() && request.length() <= 64);
        Header h = lock(code);
        String hash = fingerprint(code, rev, name);
        var previous = db.query("SELECT request_hash,target_code FROM mch_role_change_log"
                + " WHERE tenant_no='MAIN' AND entity_no=? AND actor_no=? AND request_no=? FOR UPDATE",
                (rs, i) -> List.of(rs.getString(1), rs.getString(2)), entity, actor, request);
        if (!previous.isEmpty()) {
            version(hash.equals(previous.getFirst().getFirst()));
            return previous.getFirst().getLast();
        }
        if (!visible(h, entity) || db.queryForObject(LOCAL, Integer.class, entity) == 0) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        version(rev == h.live());
        Template t = view(h, rev, entity);
        if (!policy.accepts(t.meta(), t.points())) throw BizException.of(ErrorCode.FORBIDDEN);
        version(t.adoptedRoleCode() == null);
        validate(t.points());
        String role = BizKey.next(BizKey.MERCHANT_ROLE);
        String label = clean(name == null ? t.name() : name);
        db.update("INSERT INTO mch_role(tenant_no,entity_no,role_code,name,builtin,origin_kind,template_code,"
                + "adopted_rev,reviewed_rev,adopted_name,adopted_at,created_by)"
                + " VALUES('MAIN',?,?,?,0,'ADOPTED',?,?,?,?,CURRENT_TIMESTAMP,?)",
                entity, role, label, code, rev, rev, t.name(), actor);
        for (String point : t.points()) {
            db.update("INSERT INTO mch_role_point(tenant_no,entity_no,role_code,perm_code,granted_at)"
                    + " VALUES ('MAIN',?,?,?,CURRENT_TIMESTAMP)", entity, role, point);
        }
        log("ADOPT", entity, actor, role, "ADOPT", request, hash, null, List.of(t, label));
        return role;
    }

    @Override
    public Diff diff(Policy policy, String entity, String role) {
        String local = " FROM mch_role WHERE tenant_no='MAIN' AND entity_no=? AND role_code=?"
                + " AND deleted=0 AND builtin=0 AND template_code IS NOT NULL";
        String code = db.queryForList("SELECT template_code" + local, String.class, entity, role).stream()
                .findFirst().orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        Header h = lock(code);
        if (!visible(h, entity)) throw BizException.of(ErrorCode.FORBIDDEN);
        Template t = view(h, h.live(), entity);
        if (!policy.accepts(t.meta(), t.points())) throw BizException.of(ErrorCode.FORBIDDEN);
        version(role.equals(t.adoptedRoleCode()));
        var rows = db.query("SELECT name,version,reviewed_rev" + local + " AND template_code=? FOR UPDATE",
                (rs, i) -> new Local(rs.getString(1), rs.getLong(2), rs.getInt(3)), entity, role, code);
        version(rows.size() == 1);
        var r = rows.getFirst();
        var current = db.queryForList("SELECT perm_code FROM mch_role_point WHERE tenant_no='MAIN'"
                + " AND entity_no=? AND role_code=? ORDER BY perm_code FOR UPDATE", String.class, entity, role);
        // A migrated role with unknown baseline gets an explicit two-way comparison.
        var base = r.reviewed() == 0 ? current : points(code, r.reviewed());
        var add = t.points().stream().filter(p -> !base.contains(p) && !current.contains(p)).toList();
        var remove = base.stream().filter(p -> !t.points().contains(p) && current.contains(p)).toList();
        int count = db.queryForObject("SELECT COUNT(DISTINCT g.actor_no) FROM mch_grant g JOIN mch_store s"
                + " ON s.tenant_no=g.tenant_no AND s.store_no=g.resource_no AND s.deleted=0"
                + " WHERE g.tenant_no='MAIN' AND s.entity_no=? AND g.role_code=? AND g.grant_kind='ROLE'"
                + " AND g.resource_type='STORE' AND g.status='ACTIVE' AND g.deleted=0"
                + " AND (g.valid_from IS NULL OR g.valid_from<=CURRENT_TIMESTAMP)"
                + " AND (g.valid_to IS NULL OR g.valid_to>CURRENT_TIMESTAMP)", Integer.class, entity, role);
        return new Diff(role, r.name(), r.version(), t.name(), h.live(), current, add, remove, r.reviewed(), count);
    }

    private record Local(String name, long version, int reviewed) {}

    @Override
    public void apply(Policy policy, String entity, String actor, String role, int rev, long expected, boolean acceptName,
                      List<String> add, List<String> remove, String request) {
        check(add != null && remove != null && request != null && !request.isBlank() && request.length() <= 64);
        Diff d = diff(policy, entity, role);
        String hash = fingerprint(role, rev, JSON.writeValueAsString(List.of(expected, acceptName, add, remove)));
        var logged = db.queryForList("SELECT request_hash FROM mch_role_change_log WHERE tenant_no='MAIN'"
                + " AND entity_no=? AND actor_no=? AND request_no=? FOR UPDATE", String.class, entity, actor, request);
        if (!logged.isEmpty()) {
            version(hash.equals(logged.getFirst()));
            return;
        }
        version(d.version() == expected && d.rev() == rev && d.reviewedRev() < rev);
        check(d.add().containsAll(add) && d.remove().containsAll(remove));
        if (!add.isEmpty()) validate(add);
        var next = new TreeSet<>(d.local());
        next.addAll(add);
        next.removeAll(remove);
        check(!next.isEmpty());
        String name = acceptName ? clean(d.templateName()) : d.name();
        version(db.update("UPDATE mch_role SET name=?,reviewed_rev=?,version=version+1"
                + " WHERE tenant_no='MAIN' AND entity_no=? AND role_code=? AND version=? AND deleted=0",
                name, rev, entity, role, expected) == 1);
        for (String p : Set.copyOf(remove)) {
            db.update("DELETE FROM mch_role_point WHERE tenant_no='MAIN' AND entity_no=? AND role_code=?"
                    + " AND perm_code=?", entity, role, p);
        }
        for (String p : Set.copyOf(add)) {
            db.update("INSERT INTO mch_role_point(tenant_no,entity_no,role_code,perm_code,granted_at)"
                    + " VALUES ('MAIN',?,?,?,CURRENT_TIMESTAMP)", entity, role, p);
        }
        log("APPLY", entity, actor, role, "APPLY", request, hash, d, List.of(name, next, rev));
    }
}
