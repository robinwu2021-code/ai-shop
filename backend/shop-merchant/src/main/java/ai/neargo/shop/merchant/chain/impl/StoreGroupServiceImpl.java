package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.chain.ChainOperationModels.StoreGroupItem;
import ai.neargo.shop.merchant.chain.StoreGroupService;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 门店分组（n_base 四域 WP6，AC10）。
 *
 * <p>持久层沿用 {@link ManagementRepository}（平台库 JdbcTemplate）而不是 MyBatis-Plus：整组覆盖要在集团锁、连锁行锁下与
 * 成员校验（{@code mch_chain_store}）、统一防重重放、统一审计同在一个平台事务里，和连锁的其他命令同一套仓储（见
 * {@code ChainServiceImpl} 类注释）；另起 Mapper 会让一条命令跨两种访问方式与两个事务管理器。
 *
 * <p>删掉的分组连同成员一起物理删除（表注「整组覆盖保存，不留历史」）；挂在它上面的 {@code STORE_GROUP} 授权随之不再覆盖任何门店。
 */
@Service
public class StoreGroupServiceImpl implements StoreGroupService {

    private static final String ACTION = "STORE_GROUPS_REPLACE";

    private final ManagementRepository db;
    private final ManagementScopeService scopes;
    private final ChainAccess access;

    public StoreGroupServiceImpl(ManagementRepository db, ManagementScopeService scopes) {
        this.db = db;
        this.scopes = scopes;
        this.access = new ChainAccess(db, scopes);
    }

    @Override
    public List<Map<String, Object>> list(Actor a, String chainNo) {
        access.require(a, access.group(a, chainNo), chainNo, "chain.manage");
        return groups(a, chainNo);
    }

    private List<Map<String, Object>> groups(Actor a, String chainNo) {
        var result = new ArrayList<Map<String, Object>>();
        for (var row : db.rows("SELECT * FROM mch_store_group WHERE tenant_no=? AND chain_no=? AND deleted=0 ORDER BY id", a.tenantNo(), chainNo)) {
            var item = new LinkedHashMap<String, Object>();
            item.put("groupNo", str(row, "group_no"));
            item.put("name", str(row, "name"));
            item.put("storeNos", db.rows("SELECT store_no FROM mch_store_group_member WHERE tenant_no=? AND group_no=? ORDER BY store_no",
                    a.tenantNo(), str(row, "group_no")).stream().map(r -> str(r, "store_no")).toList());
            item.put("rule", str(row, "release_rule"));
            item.put("floatBp", row.get("float_bp") == null ? null : num(row, "float_bp"));
            item.put("revision", num(row, "version"));
            result.add(item);
        }
        return result;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> replace(Actor a, String chainNo, List<StoreGroupItem> groups, String key) {
        String m = access.group(a, chainNo);
        var digest = hash(db.encode(groups));
        var result = db.write(() -> {
            scopes.lock(a, m);
            access.require(a, m, chainNo, "chain.manage");
            String command = db.commandId(a, chainNo, ACTION, key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            access.lockChain(a, chainNo);
            var names = new HashSet<String>();
            var kept = new LinkedHashSet<String>();
            for (var g : groups) {
                if (!names.add(name(g)) || "FLOAT".equals(g.rule()) != (g.floatBp() != null) || g.groupNo() != null && !kept.add(g.groupNo()))
                    throw BizException.of(ErrorCode.CHAIN_STORE_GROUP_RULE_INVALID);
            }
            Set<String> members = new HashSet<>();
            db.rows("SELECT store_no FROM mch_chain_store WHERE tenant_no=? AND chain_no=? AND status='ACTIVE' AND deleted=0", a.tenantNo(), chainNo)
                    .forEach(r -> members.add(str(r, "store_no")));
            for (var g : groups)
                if (!members.containsAll(g.storeNos())) throw BizException.of(ErrorCode.CHAIN_STORE_GROUP_MEMBER_INVALID);
            Set<String> existing = new HashSet<>();
            db.rows("SELECT group_no FROM mch_store_group WHERE tenant_no=? AND chain_no=? AND deleted=0", a.tenantNo(), chainNo)
                    .forEach(r -> existing.add(str(r, "group_no")));
            if (!existing.containsAll(kept)) throw BizException.of(ErrorCode.NOT_FOUND);
            var at = Timestamp.from(Instant.now());
            for (String gone : existing) {
                if (kept.contains(gone)) {
                    // 先让出名字：两组互换名字时不撞连锁内唯一名
                    db.update("UPDATE mch_store_group SET name=group_no WHERE tenant_no=? AND group_no=?", a.tenantNo(), gone);
                    continue;
                }
                db.update("DELETE FROM mch_store_group_member WHERE tenant_no=? AND group_no=?", a.tenantNo(), gone);
                db.update("DELETE FROM mch_store_group WHERE tenant_no=? AND group_no=?", a.tenantNo(), gone);
            }
            for (var g : groups) {
                String no = g.groupNo();
                if (no == null) {
                    no = BizKey.next(BizKey.STORE_GROUP);
                    var row = db.base(a);
                    row.put("group_no", no);
                    row.put("chain_no", chainNo);
                    row.put("name", name(g));
                    row.put("release_rule", g.rule());
                    row.put("float_bp", g.floatBp());
                    db.insert("mch_store_group", row);
                } else {
                    db.update("UPDATE mch_store_group SET name=?,release_rule=?,float_bp=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND group_no=?",
                            name(g), g.rule(), g.floatBp(), at, a.actorKey(), a.tenantNo(), no);
                    db.update("DELETE FROM mch_store_group_member WHERE tenant_no=? AND group_no=?", a.tenantNo(), no);
                }
                for (String store : new LinkedHashSet<>(g.storeNos()))
                    db.update("INSERT INTO mch_store_group_member (tenant_no,group_no,store_no,created_at,created_by) VALUES (?,?,?,?,?)",
                            a.tenantNo(), no, store, at, a.actorKey());
            }
            var saved = new LinkedHashMap<String, Object>();
            saved.put("items", groups(a, chainNo));
            db.emit(a, command, chainNo, ACTION, digest, saved);
            return saved;
        });
        return (List<Map<String, Object>>) result.get("items");
    }

    private static String name(StoreGroupItem g) {
        return Normalizer.normalize(g.name().trim(), Normalizer.Form.NFC);
    }
}
