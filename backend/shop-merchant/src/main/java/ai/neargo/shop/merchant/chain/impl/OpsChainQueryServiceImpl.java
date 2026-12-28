package ai.neargo.shop.merchant.chain.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ai.neargo.shop.merchant.chain.OpsChainQueryService;
import ai.neargo.shop.merchant.mapper.OpsChainMapper;
import ai.neargo.shop.merchant.mapper.OpsChainMapper.ChainQuery;
import ai.neargo.shop.spi.org.StoreChainPort;
import ai.neargo.shop.spi.user.StoreState;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** {@link OpsChainQueryService} 实现：只读，经 {@link OpsChainMapper}（平台句柄 + 数据域）。 */
@Service
@Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
        isolation = Isolation.REPEATABLE_READ)
public class OpsChainQueryServiceImpl implements OpsChainQueryService {

    private final OpsChainMapper mapper;

    public OpsChainQueryServiceImpl(OpsChainMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public PageData<ChainRow> chains(String keyword, String managementNo, String brandNo, String status,
                                     long page, long size) {
        var q = new ChainQuery(blank(keyword), blank(managementNo), blank(brandNo), blank(status));
        long total = mapper.countChains(q);
        List<ChainRow> rows = total == 0 ? List.of()
                : withNames(mapper.chains(q, size, (page - 1) * size)).stream()
                        .map(r -> new ChainRow(str(r, "chain_no"), str(r, "name"), str(r, "management_no"),
                                str(r, "management_name"), brand(r), entity(r), str(r, "status"),
                                num(r, "store_count"), str(r, "stored_value_status")))
                        .toList();
        return PageData.of(rows, total, page, size);
    }

    private List<Map<String, Object>> withNames(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) return rows;
        var keys = rows.stream().map(r -> str(r, "chain_no")).toList();
        var names = new LinkedHashMap<String, Map<String, Object>>();
        for (var label : mapper.displayNames(keys)) names.put(str(label, "chain_no"), label);
        return rows.stream().map(row -> {
            Map<String, Object> result = new LinkedHashMap<>(row);
            result.putAll(names.getOrDefault(str(row, "chain_no"), Map.of()));
            return result;
        }).toList();
    }

    @Override
    public ChainDetail chain(String chainNo) {
        var chain = mapper.chain(chainNo);
        if (chain == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        var r = withNames(List.of(chain)).getFirst();
        Designation active = null;
        Designation pending = null;
        for (var d : mapper.designations(chainNo)) {
            var v = new Designation(str(d, "designation_no"), str(d, "entity_no"), str(d, "entity_name"),
                    (int) num(d, "version_index"), str(d, "status"), millis(d.get("effective_at")));
            if ("ACTIVE".equals(v.status()) && active == null) {
                active = v;
            } else if ("DRAFT".equals(v.status()) && pending == null) {
                pending = v;
            }
        }
        return new ChainDetail(str(r, "chain_no"), str(r, "name"), str(r, "management_no"), str(r, "management_name"),
                brand(r), entity(r), str(r, "status"), num(r, "store_count"), str(r, "stored_value_status"),
                num(r, "version"), active, pending);
    }

    @Override
    public List<ChainMember> stores(String chainNo) {
        var c = mapper.chain(chainNo);
        if (c == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return mapper.members(chainNo).stream().map(r -> {
            // 直营 / 加盟、是否清分只由端口的连锁事实判，这里不重写规则
            var fact = new StoreChainPort.Chain(chainNo, str(c, "brand_no"), str(c, "management_no"),
                    str(c, "entity_no"), str(r, "entity_no"), str(r, "entity_management_no"), 0L);
            var state = StoreState.of(str(r, "status"), str(r, "business_state"), str(r, "pause_reason"),
                    str(r, "offline_violation_no"), bool(r.get("plan_suspended")), bool(r.get("accepting_orders")));
            return new ChainMember(str(r, "store_no"), str(r, "name"), str(r, "entity_no"), str(r, "entity_name"),
                    fact.ownership().name(), fact.clearingRequired(), state, millis(r.get("joined_at")));
        }).toList();
    }

    @Override
    public PageData<BrandRow> brands(String keyword, String managementNo, long page, long size) {
        String k = blank(keyword);
        String m = blank(managementNo);
        long total = mapper.countBrands(k, m);
        List<BrandRow> rows = total == 0 ? List.of()
                : mapper.brands(k, m, size, (page - 1) * size).stream()
                        .map(r -> new BrandRow(str(r, "brand_no"), str(r, "name"), str(r, "management_no"),
                                str(r, "management_name"), str(r, "trademark_holder_entity_no"), str(r, "status"),
                                num(r, "chain_count")))
                        .toList();
        return PageData.of(rows, total, page, size);
    }

    @Override
    public Map<String, StoreChainRef> refsOf(Collection<String> storeNos) {
        if (storeNos == null || storeNos.isEmpty()) {
            return Map.of();
        }
        var out = new LinkedHashMap<String, StoreChainRef>();
        var rows = mapper.chainsOfStores(storeNos);
        if (rows.isEmpty()) return out;
        var groups = new LinkedHashMap<String, String>();
        for (var group : mapper.storeGroups(rows.stream().map(r -> str(r, "store_no")).toList())) {
            groups.put(str(group, "store_no"), str(group, "store_management_no"));
        }
        for (var r : rows) {
            var fact = new StoreChainPort.Chain(str(r, "chain_no"), str(r, "brand_no"), str(r, "management_no"),
                    str(r, "chain_entity_no"), str(r, "store_entity_no"), groups.get(str(r, "store_no")),
                    num(r, "scope_revision"));
            out.put(str(r, "store_no"), new StoreChainRef(fact.chainNo(), str(r, "chain_name"), fact.ownership().name()));
        }
        return out;
    }

    @Override
    public List<String> memberStoreNos(String chainNo) {
        return mapper.memberStoreNos(chainNo);
    }

    private static BrandRef brand(Map<String, Object> r) {
        return new BrandRef(str(r, "brand_no"), str(r, "brand_name"));
    }

    private static EntityRef entity(Map<String, Object> r) {
        return new EntityRef(str(r, "entity_no"), str(r, "entity_name"));
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String str(Map<String, Object> r, String key) {
        Object v = r.get(key);
        return v == null ? null : v.toString();
    }

    private static long num(Map<String, Object> r, String key) {
        return r.get(key) instanceof Number n ? n.longValue() : 0L;
    }

    private static Boolean bool(Object v) {
        return v == null ? null : v instanceof Boolean b ? b : v instanceof Number n ? n.intValue() != 0 : null;
    }

    /** 与门店 {@code pausedAt} 同一换算：库里的本地时刻按系统时区转 epoch 毫秒 */
    private static Long millis(Object v) {
        if (v instanceof java.sql.Timestamp t) {
            return t.getTime();
        }
        if (v instanceof LocalDateTime t) {
            return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }
        return null;
    }
}
