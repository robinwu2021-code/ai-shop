package ai.neargo.shop.food.mapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 一次查询内用批次号、菜号对齐归属，绝不把结果复用到下一次移菜之后。
 * 份覆盖整道菜的归属，但保留没分出去时的桌号用于退菜（TDD-餐饮赠菜合并与按份拆 §3.1）。
 */
public interface DishOwnership {
    record Line(long batchId, Long lineId, String batchNo, String foodLineNo, String original, String batchCheck) { }

    record Move(String foodLineNo, String checkNo, String portionNo) { }

    record Owner(String batchNo, String foodLineNo, String checkNo, String homeCheckNo, String portionNo) { }

    /** 非空 IN 参数分块，单次调用内去重。 */
    static <T> List<T> collect(Collection<String> keys, Function<List<String>, List<T>> query) {
        var unique = new ArrayList<>(new LinkedHashSet<>(keys));
        var found = new ArrayList<T>();
        for (int i = 0; i < unique.size(); i += 500) {
            found.addAll(query.apply(unique.subList(i, Math.min(i + 500, unique.size()))));
        }
        return found;
    }

    /** 批次没有菜时保留原始空行。拆过份后即使所有份都移走，也不能再回退到原桌。 */
    static List<Owner> resolve(List<Line> lines, List<Move> moves) {
        var homes = new HashMap<String, String>();
        var portions = new HashMap<String, List<Move>>();
        for (var move : moves) {
            if (move.portionNo() == null) {
                homes.put(move.foodLineNo(), move.checkNo());
            } else {
                portions.computeIfAbsent(move.foodLineNo(), key -> new ArrayList<>()).add(move);
            }
        }
        var result = new LinkedHashSet<Owner>();
        for (var line : lines) {
            String fallback = line.batchCheck() == null ? line.original() : line.batchCheck();
            String home = homes.getOrDefault(line.foodLineNo(), fallback);
            var parts = portions.get(line.foodLineNo());
            if (parts == null) {
                result.add(new Owner(line.batchNo(), line.foodLineNo(), home, home, null));
            } else {
                for (var part : parts) {
                    result.add(new Owner(line.batchNo(), line.foodLineNo(), part.checkNo(), home, part.portionNo()));
                }
            }
        }
        return List.copyOf(result);
    }

    String NUMBERS = "<foreach collection='numbers' item='no' open='(' separator=',' close=')'>#{no}</foreach>";

    @Select("<script>SELECT batch_no FROM fnb_order_batch WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND store_no=#{store} AND deleted=0 AND check_no IN " + NUMBERS
            + " UNION SELECT batch_no FROM fnb_check_batch_membership WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND deleted=0 AND detached_at IS NULL AND check_no IN " + NUMBERS + "</script>")
    List<String> batchCandidates(@Param("entity") String entity, @Param("store") String store,
            @Param("numbers") List<String> checks);

    @Select("<script>SELECT batch_no FROM fnb_check_line_membership WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND store_no=#{store} AND deleted=0 AND active_line_no IS NOT NULL AND check_no IN " + NUMBERS
            + " UNION SELECT batch_no FROM fnb_order_line_portion WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND status='ACTIVE' AND deleted=0 AND check_no IN " + NUMBERS + "</script>")
    List<String> dishCandidates(@Param("entity") String entity, @Param("store") String store,
            @Param("numbers") List<String> checks);

    @Select("<script>SELECT b.id AS batch_id,l.id AS line_id,b.batch_no,l.food_line_no,b.check_no AS original,"
            + " bm.check_no AS batch_check FROM fnb_order_batch b LEFT JOIN fnb_order_line l"
            + " ON l.tenant_no=b.tenant_no AND l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
            + " LEFT JOIN fnb_check_batch_membership bm ON bm.tenant_no=b.tenant_no AND bm.entity_no=b.entity_no"
            + " AND bm.batch_no=b.batch_no AND bm.deleted=0 AND bm.detached_at IS NULL"
            + " WHERE b.tenant_no='MAIN' AND b.entity_no=#{entity} AND b.deleted=0"
            + " <if test='store != null'>AND b.store_no=#{store}</if> AND b.batch_no IN " + NUMBERS + "</script>")
    List<Line> ownershipLines(@Param("entity") String entity, @Param("store") String store,
            @Param("numbers") List<String> batches);

    @Select("<script>SELECT active_line_no AS food_line_no,check_no,NULL AS portion_no"
            + " FROM fnb_check_line_membership WHERE tenant_no='MAIN' AND entity_no=#{entity} AND deleted=0"
            + " AND active_line_no IN " + NUMBERS
            + " UNION ALL SELECT food_line_no,check_no,portion_no FROM fnb_order_line_portion"
            + " WHERE tenant_no='MAIN' AND entity_no=#{entity} AND status='ACTIVE' AND deleted=0"
            + " AND food_line_no IN " + NUMBERS + "</script>")
    List<Move> dishMoves(@Param("entity") String entity, @Param("numbers") List<String> lines);

    /** 只查碰过指定账单的批次。候选可含后来移走的菜，必须合并完归属再按账单筛选。 */
    default List<Owner> checkCandidates(String entity, String store, Collection<String> checks) {
        var batches = collect(checks, group -> batchCandidates(entity, store, group));
        batches.addAll(collect(checks, group -> dishCandidates(entity, store, group)));
        return batchOwners(entity, store, batches);
    }

    /** 跨块仍按批次和菜的写入顺序返回，保持结账与操作指纹稳定。 */
    default List<Owner> batchOwners(String entity, String store, Collection<String> batches) {
        var lines = collect(batches, group -> ownershipLines(entity, store, group));
        lines.sort(Comparator.comparingLong(Line::batchId)
                .thenComparing(Line::lineId, Comparator.nullsFirst(Comparator.naturalOrder())));
        var numbers = lines.stream().map(Line::foodLineNo).filter(Objects::nonNull).toList();
        return resolve(lines, collect(numbers, group -> dishMoves(entity, group)));
    }
}
