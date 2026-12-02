package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementModels.text;
import static ai.neargo.shop.merchant.brand.ManagementRepository.bool;
import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.instant;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.chain.ChainDispatchService;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 总部下发与门店套用（n_base 四域 WP5）。
 *
 * <p>持久层沿用 {@link ManagementRepository}（平台库 JdbcTemplate）而不是 MyBatis-Plus：新建下发与连锁命令一样要在集团行锁内、
 * 走统一防重重放与统一审计（{@code commandId / replay / emit}），且与成员、门店行在同一个平台事务里读；
 * 另起一套 Mapper 会让一条命令跨两种访问方式（同 {@link ChainServiceImpl} 的理由）。
 *
 * <p>{@code mch_hq_release(+_store)} 没有租户列：下发按连锁号（租户内唯一）与门店号定位，读写都带上连锁号。
 */
@Service
public class ChainDispatchServiceImpl implements ChainDispatchService {

    private static final String RELEASED = "RELEASED";
    private static final String WITHDRAWN = "WITHDRAWN";
    private static final String PENDING = "PENDING";
    private static final String APPLIED = "APPLIED";
    private static final int LIST_LIMIT = 100;

    private final ManagementRepository db;
    private final ManagementScopeService scopes;
    private final ChainScopeResolver resolver;
    private final ObjectMapper json;
    private final GoodsQueryPort goods;

    public ChainDispatchServiceImpl(ManagementRepository db, ManagementScopeService scopes, ChainScopeResolver resolver,
            ObjectMapper json, GoodsQueryPort goods) {
        this.db = db;
        this.scopes = scopes;
        this.resolver = resolver;
        this.json = json;
        this.goods = goods;
    }

    // ---------------------------------------------------------------- 连锁、权限与下发对象

    private Map<String, Object> chain(Actor a, String chainNo) {
        var row = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0", a.tenantNo(), text(chainNo, 64));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    /** 进得了集团、且有这个连锁的下发权限（集团所有人天然有） */
    private void require(Actor a, String m, String chainNo) {
        scopes.resolve(a, m);
        if (!scopes.can(a, m, "CHAIN", chainNo, "chain.goods.release")) throw BizException.of(ErrorCode.CHAIN_PERMISSION_DENIED);
    }

    /** 本连锁在用成员（含门店生命周期），按门店号排 */
    private List<Map<String, Object>> members(Actor a, String chainNo) {
        return db.rows("SELECT s.store_no,s.name,s.entity_no,s.status FROM mch_chain_store b"
                + " JOIN mch_store s ON s.tenant_no=b.tenant_no AND s.store_no=b.store_no AND s.deleted=0"
                + " WHERE b.tenant_no=? AND b.chain_no=? AND b.status='ACTIVE' AND b.deleted=0 ORDER BY s.store_no LIMIT 1000",
                a.tenantNo(), chainNo);
    }

    /** 下发对象 = 在用成员里生命周期 ACTIVE 的（停业 / 下线 / 套餐只读照收，待开业 / 停用 / 关店不收） */
    private static boolean target(Map<String, Object> member) {
        return "ACTIVE".equals(str(member, "status"));
    }

    /**
     * 按范围挑出这次要发的店。ALL = 全部可收成员；STORES = 指定店，其中有不能收的 → 70124；
     * GROUPS = 本连锁这些分组（{@code mch_store_group}）的成员并集，只取可收的，一家都没有 → 70124，分组不属本连锁 → 404。
     */
    private List<Map<String, Object>> targets(Actor a, String chainNo, DispatchCreate c) {
        var all = members(a, chainNo).stream().filter(ChainDispatchServiceImpl::target).toList();
        if ("GROUPS".equals(c.scope())) return groupTargets(a, chainNo, c.groupNos(), all);
        if (!"STORES".equals(c.scope())) {
            if (all.isEmpty()) throw BizException.of(ErrorCode.CHAIN_DISPATCH_STORE_NOT_TARGET);
            return all;
        }
        if (c.storeNos() == null || c.storeNos().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var byNo = new HashMap<String, Map<String, Object>>();
        all.forEach(m -> byNo.put(str(m, "store_no"), m));
        var picked = new ArrayList<Map<String, Object>>();
        for (String no : new LinkedHashSet<>(c.storeNos())) {
            var m = byNo.get(no);
            if (m == null) throw BizException.of(ErrorCode.CHAIN_DISPATCH_STORE_NOT_TARGET);
            picked.add(m);
        }
        picked.sort((x, y) -> str(x, "store_no").compareTo(str(y, "store_no")));
        return picked;
    }

    private List<Map<String, Object>> groupTargets(Actor a, String chainNo, List<String> groupNos,
                                                   List<Map<String, Object>> all) {
        if (groupNos == null || groupNos.isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var wanted = new LinkedHashSet<>(groupNos);
        var inGroups = new java.util.HashSet<String>();
        for (String g : wanted) {
            if (db.one("SELECT group_no FROM mch_store_group WHERE tenant_no=? AND chain_no=? AND group_no=? AND deleted=0",
                    a.tenantNo(), chainNo, text(g, 64)) == null) throw BizException.of(ErrorCode.NOT_FOUND);
            db.rows("SELECT store_no FROM mch_store_group_member WHERE tenant_no=? AND group_no=?", a.tenantNo(), g)
                    .forEach(m -> inGroups.add(str(m, "store_no")));
        }
        var picked = all.stream().filter(m -> inGroups.contains(str(m, "store_no")))
                .sorted((x, y) -> str(x, "store_no").compareTo(str(y, "store_no"))).toList();
        if (picked.isEmpty()) throw BizException.of(ErrorCode.CHAIN_DISPATCH_STORE_NOT_TARGET);
        return picked;
    }

    private Map<String, Object> release(String chainNo, String dispatchNo, boolean lock) {
        var row = db.one("SELECT * FROM mch_hq_release WHERE release_no=? AND chain_no=?" + (lock ? " FOR UPDATE" : ""),
                text(dispatchNo, 64), chainNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private static String at(Object value) {
        var i = instant(value);
        return i == null ? null : i.toString();
    }

    /** 下发摘要；{@code counts} 为各状态的店数 */
    private static Map<String, Object> summary(Map<String, Object> r, Map<String, Long> counts) {
        var item = new LinkedHashMap<String, Object>();
        item.put("dispatchNo", str(r, "release_no"));
        item.put("kind", str(r, "release_type"));
        item.put("title", str(r, "title"));
        item.put("scope", str(r, "dispatch_scope"));
        item.put("keepLocalPrice", bool(r, "keep_local_price"));
        item.put("effectiveAt", at(r.get("effective_at")));
        item.put("status", str(r, "status"));
        item.put("storeCount", num(r, "store_count"));
        item.put("applied", counts.getOrDefault(APPLIED, 0L));
        item.put("pending", counts.getOrDefault(PENDING, 0L));
        item.put("releasedAt", at(r.get("released_at")));
        return item;
    }

    private Map<String, Long> counts(String dispatchNo) {
        var counts = new HashMap<String, Long>();
        db.rows("SELECT status,COUNT(*) AS total FROM mch_hq_release_store WHERE release_no=? GROUP BY status", dispatchNo)
                .forEach(r -> counts.put(str(r, "status"), num(r, "total")));
        return counts;
    }

    // ---------------------------------------------------------------- 总部侧

    @Override
    public List<Map<String, Object>> list(Actor a, String chainNo) {
        require(a, str(chain(a, chainNo), "management_no"), chainNo);
        var releases = db.rows("SELECT * FROM mch_hq_release WHERE chain_no=? ORDER BY id DESC LIMIT " + LIST_LIMIT, chainNo);
        var counts = new HashMap<String, Map<String, Long>>();
        db.rows("SELECT rs.release_no,rs.status,COUNT(*) AS total FROM mch_hq_release_store rs"
                + " JOIN mch_hq_release r ON r.release_no=rs.release_no WHERE r.chain_no=? GROUP BY rs.release_no,rs.status", chainNo)
                .forEach(r -> counts.computeIfAbsent(str(r, "release_no"), k -> new HashMap<>()).put(str(r, "status"), num(r, "total")));
        return releases.stream().map(r -> summary(r, counts.getOrDefault(str(r, "release_no"), Map.of()))).toList();
    }

    @Override
    public Map<String, Object> create(Actor a, String chainNo, DispatchCreate c, String key) {
        text(key, 64);
        var chain = chain(a, chainNo);
        String m = str(chain, "management_no");
        var digest = hash(db.encode(c));
        return db.write(() -> {
            scopes.lock(a, m);
            require(a, m, chainNo);
            String command = db.commandId(a, chainNo, "CHAIN_DISPATCH_CREATE", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            var stores = targets(a, chainNo, c);
            var now = Timestamp.from(Instant.now());
            String no = BizKey.next(BizKey.HQ_DISPATCH);
            var row = new LinkedHashMap<String, Object>();
            row.put("release_no", no);
            row.put("entity_no", str(chain, "entity_no"));
            row.put("chain_no", chainNo);
            row.put("title", c.title() == null || c.title().isBlank() ? c.kind() : c.title().trim());
            row.put("release_type", c.kind());
            row.put("payload", db.encode(c.payload()));
            row.put("dispatch_scope", c.scope());
            row.put("group_nos", "GROUPS".equals(c.scope()) ? db.encode(List.copyOf(new LinkedHashSet<>(c.groupNos()))) : null);
            row.put("keep_local_price", Boolean.TRUE.equals(c.keepLocalPrice()) ? 1 : 0);
            row.put("apply_mode", "MANUAL");
            row.put("effective_at", c.effectiveAt() == null ? now : Timestamp.from(c.effectiveAt()));
            row.put("status", RELEASED);
            row.put("store_count", stores.size());
            row.put("released_by", a.actorKey());
            row.put("released_at", now);
            row.put("version", 0);
            row.put("created_at", now);
            row.put("created_by", a.actorKey());
            row.put("updated_at", now);
            row.put("updated_by", a.actorKey());
            db.insert("mch_hq_release", row);
            for (var s : stores) {
                var line = new LinkedHashMap<String, Object>();
                line.put("release_no", no);
                line.put("store_no", str(s, "store_no"));
                line.put("status", PENDING);
                line.put("version", 0);
                line.put("created_at", now);
                line.put("created_by", a.actorKey());
                line.put("updated_at", now);
                line.put("updated_by", a.actorKey());
                db.insert("mch_hq_release_store", line);
            }
            var result = summary(release(chainNo, no, false), Map.of(PENDING, (long) stores.size()));
            db.emit(a, command, chainNo, "CHAIN_DISPATCH_CREATE", digest, result);
            return result;
        });
    }

    @Override
    public Map<String, Object> preview(Actor a, String chainNo, DispatchCreate c) {
        var chain = chain(a, chainNo);
        require(a, str(chain, "management_no"), chainNo);
        var stores = targets(a, chainNo, c);
        var skuNos = "PRICE".equals(c.kind()) ? priceSkus(c.payload()) : List.<String>of();
        var items = new ArrayList<Map<String, Object>>();
        for (var s : stores) {
            var item = new LinkedHashMap<String, Object>();
            item.put("storeNo", str(s, "store_no"));
            item.put("name", str(s, "name"));
            if (!skuNos.isEmpty()) {
                // 调价：这家店有几件已单独定过本地价 —— keepLocalPrice 时门店可选择保留
                item.put("localPriceSkus", goods.storePrices(Map.of(str(s, "entity_no"), str(s, "store_no")), skuNos).size());
            }
            items.add(item);
        }
        var skipped = new ArrayList<Map<String, Object>>();
        if (!"STORES".equals(c.scope())) {
            for (var s : members(a, chainNo)) {
                if (!target(s)) skipped.add(Map.of("storeNo", str(s, "store_no"), "name", Objects.toString(str(s, "name"), ""),
                        "lifecycle", Objects.toString(str(s, "status"), "")));
            }
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("kind", c.kind());
        result.put("scope", c.scope());
        result.put("total", items.size());
        result.put("stores", items);
        result.put("skipped", skipped);
        return result;
    }

    /** 调价内容里的 SKU 号：{@code items[].skuNo} */
    private static List<String> priceSkus(Map<String, Object> payload) {
        if (!(payload.get("items") instanceof List<?> items)) return List.of();
        var skus = new LinkedHashSet<String>();
        for (Object item : items) {
            if (item instanceof Map<?, ?> line && line.get("skuNo") instanceof String sku && !sku.isBlank()) skus.add(sku);
        }
        return List.copyOf(skus);
    }

    @Override
    public Map<String, Object> progress(Actor a, String chainNo, String dispatchNo) {
        require(a, str(chain(a, chainNo), "management_no"), chainNo);
        var r = release(chainNo, dispatchNo, false);
        var stores = new ArrayList<Map<String, Object>>();
        long applied = 0, pending = 0, failed = 0;
        for (var s : db.rows("SELECT rs.store_no,rs.status,rs.applied_at,rs.read_at,rs.nudged_at,rs.fail_reason,st.name"
                + " FROM mch_hq_release_store rs LEFT JOIN mch_store st ON st.tenant_no=? AND st.store_no=rs.store_no AND st.deleted=0"
                + " WHERE rs.release_no=? ORDER BY rs.store_no", a.tenantNo(), str(r, "release_no"))) {
            String status = str(s, "status");
            if (APPLIED.equals(status)) applied++;
            else if (PENDING.equals(status)) pending++;
            else if ("FAILED".equals(status)) failed++;
            var item = new LinkedHashMap<String, Object>();
            item.put("storeNo", str(s, "store_no"));
            item.put("name", str(s, "name"));
            item.put("status", status);
            item.put("appliedAt", at(s.get("applied_at")));
            item.put("readAt", at(s.get("read_at")));
            item.put("nudgedAt", at(s.get("nudged_at")));
            item.put("failReason", str(s, "fail_reason"));
            stores.add(item);
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("dispatchNo", str(r, "release_no"));
        result.put("status", str(r, "status"));
        result.put("total", (long) stores.size());
        result.put("applied", applied);
        result.put("pending", pending);
        result.put("failed", failed);
        result.put("stores", stores);
        return result;
    }

    @Override
    public Map<String, Object> nudge(Actor a, String chainNo, String dispatchNo) {
        require(a, str(chain(a, chainNo), "management_no"), chainNo);
        var r = release(chainNo, dispatchNo, false);
        if (!RELEASED.equals(str(r, "status"))) throw BizException.of(ErrorCode.CHAIN_DISPATCH_CLOSED);
        int nudged = db.update("UPDATE mch_hq_release_store SET nudged_at=?,version=version+1,updated_at=?,updated_by=?"
                + " WHERE release_no=? AND status=?", Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), a.actorKey(),
                str(r, "release_no"), PENDING);
        return Map.of("dispatchNo", str(r, "release_no"), "nudged", nudged);
    }

    @Override
    public Map<String, Object> withdraw(Actor a, String chainNo, String dispatchNo) {
        String m = str(chain(a, chainNo), "management_no");
        return db.write(() -> {
            scopes.lock(a, m);
            require(a, m, chainNo);
            var r = release(chainNo, dispatchNo, true);
            String no = str(r, "release_no");
            if (RELEASED.equals(str(r, "status"))) {
                var now = Timestamp.from(Instant.now());
                db.update("UPDATE mch_hq_release SET status=?,version=version+1,updated_at=?,updated_by=? WHERE release_no=? AND status=?",
                        WITHDRAWN, now, a.actorKey(), no, RELEASED);
                db.audit().record("CHAIN_DISPATCH_WITHDRAW", ManagementRepository.auditTarget(a.tenantNo(), chainNo), a.actorKey(), false, null,
                        db.encode(Map.of("dispatchNo", no)));
            } else if (!WITHDRAWN.equals(str(r, "status"))) {
                throw BizException.of(ErrorCode.CHAIN_DISPATCH_CLOSED);
            }
            return summary(release(chainNo, no, false), counts(no));
        });
    }

    // ---------------------------------------------------------------- 门店侧

    /** 本店在这次下发里的那一行（连同下发本身）；本店不在这次下发里 → 404 */
    private Map<String, Object> line(String chainNo, String storeNo, String dispatchNo, boolean lock) {
        var row = db.one("SELECT * FROM mch_hq_release_store WHERE release_no=? AND store_no=?" + (lock ? " FOR UPDATE" : ""),
                text(dispatchNo, 64), storeNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        release(chainNo, dispatchNo, false);
        return row;
    }

    /** 门店看到的状态：下发撤回了、本店还没套用的，显示 WITHDRAWN */
    private static String storeStatus(Map<String, Object> release, Map<String, Object> line) {
        return WITHDRAWN.equals(str(release, "status")) && PENDING.equals(str(line, "status")) ? WITHDRAWN : str(line, "status");
    }

    private Map<String, Object> detail(Map<String, Object> r, Map<String, Object> line) {
        var item = new LinkedHashMap<String, Object>();
        item.put("dispatchNo", str(r, "release_no"));
        item.put("kind", str(r, "release_type"));
        item.put("title", str(r, "title"));
        item.put("summary", str(r, "content_summary"));
        item.put("payload", r.get("payload") == null ? Map.of() : db.decode(r.get("payload")));
        item.put("effectiveAt", at(r.get("effective_at")));
        item.put("keepLocalPrice", bool(r, "keep_local_price"));
        item.put("status", storeStatus(r, line));
        item.put("appliedAt", at(line.get("applied_at")));
        item.put("kept", line.get("kept") == null ? List.of() : kept(line.get("kept")));
        item.put("readAt", at(line.get("read_at")));
        item.put("nudgedAt", at(line.get("nudged_at")));
        return item;
    }

    /** 保留项按 JSON 数组存；MySQL 的 json 列与测试库的文本列读回来都是字符串 */
    private List<String> kept(Object value) {
        Object parsed = json.readValue(value.toString(), Object.class);
        if (parsed instanceof String text) parsed = json.readValue(text, Object.class);
        if (!(parsed instanceof List<?> list)) return List.of();
        return list.stream().map(String::valueOf).toList();
    }

    @Override
    public List<Map<String, Object>> storeList(Actor a, String storeNo) {
        String chainNo = resolver.chain(a, null, storeNo);
        var result = new ArrayList<Map<String, Object>>();
        for (var r : db.rows("SELECT r.release_no,r.release_type,r.title,r.effective_at,r.status AS release_status,rs.status"
                + " FROM mch_hq_release_store rs JOIN mch_hq_release r ON r.release_no=rs.release_no"
                + " WHERE rs.store_no=? AND r.chain_no=? ORDER BY r.id DESC LIMIT " + LIST_LIMIT, storeNo, chainNo)) {
            var item = new LinkedHashMap<String, Object>();
            item.put("dispatchNo", str(r, "release_no"));
            item.put("kind", str(r, "release_type"));
            item.put("title", str(r, "title"));
            item.put("effectiveAt", at(r.get("effective_at")));
            item.put("status", storeStatus(Map.of("status", Objects.toString(str(r, "release_status"), "")), r));
            result.add(item);
        }
        return result;
    }

    @Override
    public Map<String, Object> storeDetail(Actor a, String storeNo, String dispatchNo) {
        String chainNo = resolver.chain(a, null, storeNo);
        var line = line(chainNo, storeNo, dispatchNo, false);
        if (line.get("read_at") == null) {
            db.update("UPDATE mch_hq_release_store SET read_at=? WHERE id=? AND read_at IS NULL", Timestamp.from(Instant.now()), line.get("id"));
            line = line(chainNo, storeNo, dispatchNo, false);
        }
        return detail(release(chainNo, dispatchNo, false), line);
    }

    @Override
    public Map<String, Object> apply(Actor a, String storeNo, DispatchApply c, String key) {
        text(key, 64);
        String chainNo = resolver.chain(a, null, storeNo);
        var keep = c.keep() == null ? List.<String>of() : List.copyOf(new LinkedHashSet<>(c.keep()));
        var digest = hash(db.encode(Map.of("dispatchNo", c.dispatchNo(), "keep", keep)));
        return db.write(() -> {
            String command = db.commandId(a, storeNo, "CHAIN_DISPATCH_APPLY", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            var line = line(chainNo, storeNo, c.dispatchNo(), true);
            var r = release(chainNo, c.dispatchNo(), false);
            if (!RELEASED.equals(str(r, "status")) || !PENDING.equals(str(line, "status")))
                throw BizException.of(ErrorCode.CHAIN_DISPATCH_CLOSED);
            if (!keep.isEmpty() && !bool(r, "keep_local_price")) throw BizException.of(ErrorCode.BAD_REQUEST);
            var now = Timestamp.from(Instant.now());
            if (db.update("UPDATE mch_hq_release_store SET status=?,applied_at=?,applied_by=?,kept=?,version=version+1,updated_at=?,updated_by=?"
                    + " WHERE id=? AND status=?", APPLIED, now, a.actorKey(), db.encode(keep), now, a.actorKey(), line.get("id"), PENDING) != 1)
                throw BizException.of(ErrorCode.CONFLICT);
            var result = detail(r, line(chainNo, storeNo, c.dispatchNo(), false));
            db.emit(a, command, storeNo, "CHAIN_DISPATCH_APPLY", digest, result);
            return result;
        });
    }
}
