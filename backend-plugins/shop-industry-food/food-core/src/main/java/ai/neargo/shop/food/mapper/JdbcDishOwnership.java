package ai.neargo.shop.food.mapper;

import ai.neargo.shop.food.entity.FoodBusinessOperationRow;
import ai.neargo.shop.food.mapper.DishOwnership.Line;
import ai.neargo.shop.food.mapper.DishOwnership.Move;
import ai.neargo.shop.food.mapper.DishOwnership.Owner;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;

/** 与 JDBC 协作、退菜和服务单共用原行业连接；只在同一次读取内拼装归属。 */
final class JdbcDishOwnership {
    private static final String BASE = " FROM fnb_order_batch b LEFT JOIN fnb_order_line l"
            + " ON l.tenant_no=b.tenant_no AND l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
            + " LEFT JOIN fnb_check_batch_membership bm ON bm.tenant_no=b.tenant_no AND bm.entity_no=b.entity_no"
            + " AND bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0"
            + " WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=? AND b.store_no=?";

    private final JdbcTemplate db;

    JdbcDishOwnership(JdbcTemplate db) {
        this.db = db;
    }

    private static String marks(Collection<?> keys) {
        return "(" + String.join(",", Collections.nCopies(keys.size(), "?")) + ")";
    }

    private static Object[] args(List<String> keys, String... scope) {
        var values = new ArrayList<>(List.of(scope));
        values.addAll(keys);
        return values.toArray();
    }

    private List<String> candidates(String entity, String store, String check) {
        var batches = new TreeSet<>(db.queryForList("SELECT batch_no FROM fnb_order_batch WHERE tenant_no='MAIN'"
                + " AND entity_no=? AND store_no=? AND deleted=0 AND check_no=?"
                + " UNION SELECT batch_no FROM fnb_check_batch_membership WHERE tenant_no='MAIN' AND entity_no=?"
                + " AND deleted=0 AND detached_at IS NULL AND check_no=?", String.class, entity, store, check,
                entity, check));
        batches.addAll(db.queryForList("SELECT batch_no FROM fnb_check_line_membership WHERE tenant_no='MAIN'"
                + " AND entity_no=? AND store_no=? AND deleted=0 AND active_line_no IS NOT NULL AND check_no=?"
                + " UNION SELECT batch_no FROM fnb_order_line_portion WHERE tenant_no='MAIN' AND entity_no=?"
                + " AND deleted=0 AND status='ACTIVE' AND check_no=?", String.class, entity, store, check, entity, check));
        return List.copyOf(batches);
    }

    List<Owner> batch(String entity, String store, String batch) {
        return owners(entity, store, List.of(batch), false);
    }

    List<Owner> line(String entity, String store, String line) {
        return owners(entity, store, List.of(line), true);
    }

    List<Owner> owned(String entity, String store, String check) {
        return owners(entity, store, candidates(entity, store, check), false).stream()
                .filter(row -> check.equals(row.checkNo())).toList();
    }

    List<String> batches(String entity, String store, String check, boolean includeEmpty) {
        return owned(entity, store, check).stream().filter(row -> includeEmpty || row.foodLineNo() != null)
                .map(Owner::batchNo).distinct().sorted().toList();
    }

    private List<Owner> owners(String entity, String store, List<String> numbers, boolean byLine) {
        var lines = DishOwnership.collect(numbers, group -> db.query(
                "SELECT b.batch_no,l.food_line_no,b.check_no,bm.check_no" + BASE
                        + (byLine ? " AND l.food_line_no IN " : " AND b.batch_no IN ") + marks(group),
                (r, i) -> new Line(0, null, r.getString(1), r.getString(2), r.getString(3), r.getString(4)),
                args(group, entity, store)));
        var keys = lines.stream().map(Line::foodLineNo).filter(Objects::nonNull).toList();
        var moves = DishOwnership.collect(keys, group -> db.query(
                "SELECT active_line_no,check_no,NULL AS portion_no FROM fnb_check_line_membership"
                        + " WHERE tenant_no='MAIN' AND entity_no=? AND deleted=0 AND active_line_no IN " + marks(group)
                        + " UNION ALL SELECT food_line_no,check_no,portion_no FROM fnb_order_line_portion"
                        + " WHERE tenant_no='MAIN' AND entity_no=? AND deleted=0 AND status='ACTIVE'"
                        + " AND food_line_no IN " + marks(group),
                (r, i) -> new Move(r.getString(1), r.getString(2), r.getString(3)), twice(group, entity)));
        return DishOwnership.resolve(lines, moves);
    }

    private static Object[] twice(List<String> keys, String entity) {
        var values = new ArrayList<>(List.of(entity));
        values.addAll(keys);
        values.add(entity);
        values.addAll(keys);
        return values.toArray();
    }

    /** 协作来源指纹必须锁住批次、菜和两层归属，且保持原来的字段顺序、空值和版本。 */
    List<FoodBusinessOperationRow> locked(String entity, String store, String check) {
        return DishOwnership.collect(candidates(entity, store, check), group -> {
            var rows = db.queryForList("SELECT l.food_line_no,l.source_line_ref,l.batch_no,l.qty,l.unit,"
                    + "l.version AS line_version,l.seat_no,l.selection_version,b.status,b.version AS batch_version,"
                    + "b.quote_ref,b.quote_hash,bm.membership_no,bm.version AS membership_version,"
                    + "b.check_no AS original_check,bm.check_no AS batch_check" + BASE
                    + " AND l.food_line_no IS NOT NULL AND b.batch_no IN " + marks(group)
                    + " ORDER BY l.batch_no,l.food_line_no FOR UPDATE", args(group, entity, store));
            var numbers = rows.stream().map(row -> (String) row.get("food_line_no")).toList();
            var memberships = new LinkedHashMap<String, Map<String, Object>>();
            var moves = new ArrayList<Move>();
            for (var move : DishOwnership.collect(numbers, lines -> db.queryForList(
                    "SELECT active_line_no,check_no,membership_no,version FROM fnb_check_line_membership"
                            + " WHERE tenant_no='MAIN' AND entity_no=? AND deleted=0 AND active_line_no IN "
                            + marks(lines) + " ORDER BY active_line_no FOR UPDATE", args(lines, entity)))) {
                String line = (String) move.get("active_line_no");
                memberships.put(line, move);
                moves.add(new Move(line, (String) move.get("check_no"), null));
            }
            moves.addAll(DishOwnership.collect(numbers, lines -> db.query(
                    "SELECT food_line_no,check_no,portion_no FROM fnb_order_line_portion WHERE tenant_no='MAIN'"
                            + " AND entity_no=? AND deleted=0 AND status='ACTIVE' AND food_line_no IN " + marks(lines),
                    (r, i) -> new Move(r.getString(1), r.getString(2), r.getString(3)), args(lines, entity))));
            var lines = rows.stream().map(row -> new Line(0, null, (String) row.get("batch_no"),
                    (String) row.get("food_line_no"), (String) row.remove("original_check"),
                    (String) row.remove("batch_check"))).toList();
            var held = new TreeSet<String>();
            for (var owner : DishOwnership.resolve(lines, moves)) {
                if (check.equals(owner.checkNo())) held.add(owner.foodLineNo());
            }
            var result = new ArrayList<FoodBusinessOperationRow>();
            for (var row : rows) {
                String line = (String) row.get("food_line_no");
                if (!held.contains(line)) continue;
                var membership = memberships.getOrDefault(line, Map.of());
                row.put("line_membership_no", membership.get("membership_no"));
                row.put("line_membership_version", membership.get("version"));
                result.add(new FoodBusinessOperationRow(row));
            }
            return result;
        });
    }

    static FoodBusinessOperationRow ownerRow(String column, String check) {
        return new FoodBusinessOperationRow(Collections.singletonMap(column, check));
    }
}
