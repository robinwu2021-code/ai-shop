package ai.neargo.shop.food.port;

import ai.neargo.shop.food.entity.FnbPrintFact;
import ai.neargo.shop.food.mapper.FoodMappers.PrintFactMapper;
import ai.neargo.shop.food.service.impl.FoodPrintServiceImpl;
import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.GuardDecision;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 餐饮的四种打印件交给共享打印中心（TDD-餐饮点餐事件与旁路 P2a）：制作单、加菜单、结帐单、预结单。
 *
 * <p>事实都是冻结在 {@code fnb_print_fact} 的文档，这里只读不重算；补印、重打按同一张出。
 * 出品单与结帐单出过就是出过（与发票同一套「历史单据照出」的守卫），退菜、划菜的单据另走 P2b。
 */
public class FoodPrintSourceFactsPortImpl implements PrintSourceFactsPort {
    private final PrintFactMapper facts;

    public FoodPrintSourceFactsPortImpl(PrintFactMapper facts) {
        this.facts = facts;
    }

    @Override
    public Set<String> sourceTypes() {
        return FoodPrintServiceImpl.SCENE_OF.keySet();
    }

    @Override
    public Set<String> scenes() {
        return new HashSet<>(FoodPrintServiceImpl.SCENE_OF.values());
    }

    /**
     * 按单据号找；没给单据号时按来源单号找，只有一张时才算找到（出品按工位分了好几张时必须给单据号）。
     */
    @Override
    public PrintFactRef resolveReference(PrintSourceReference r, PrintScope scope) {
        if (!sourceTypes().contains(r.type()) || !FoodPrintServiceImpl.SCENE_OF.get(r.type()).equals(r.scene()))
            throw new PrintFailure("print.sourceMismatch");
        var q = scoped(scope).eq("source_type", r.type());
        if (r.factNo() != null) q.eq("print_fact_no", r.factNo());
        else q.eq("source_no", r.no());
        var rows = facts.selectList(q.orderByAsc("print_fact_no").last("LIMIT 2"));
        if (rows.size() != 1) throw new PrintFailure("print.factNotFound");
        var row = rows.getFirst();
        if (!Objects.equals(r.no(), row.getSourceNo()) && !Objects.equals(r.no(), row.getPrintFactNo()))
            throw new PrintFailure("print.factNotFound");
        return FoodPrintServiceImpl.ref(row);
    }

    @Override
    public PrintFact snapshot(PrintFactRef r) {
        var row = row(r);
        return new PrintFact(r, null, null, row.getTriggerType(), row.getPrintFactNo(),
                row.getOccurredAt().toInstant(ZoneOffset.UTC), 1,
                new FrozenJson(row.getSnapshot(), row.getSnapshotHash()), Printability.READY, null, List.of());
    }

    @Override
    public PrintFactPage scan(PrintFactCursor c, int limit) {
        if (!sourceTypes().contains(c.sourceKind()) || limit < 1 || limit > 500 || c.from() == null
                || c.to() == null || c.from().isAfter(c.to())) throw new PrintFailure("print.invalidScan");
        var q = scoped(c.scope()).eq("source_type", c.sourceKind())
                .ge("created_at", utc(c.from())).le("created_at", utc(c.to()));
        if (c.watermarkAt() != null)
            q.and(w -> w.gt("created_at", utc(c.watermarkAt()))
                    .or(x -> x.eq("created_at", utc(c.watermarkAt())).gt("print_fact_no", c.watermarkNo())));
        var rows = facts.selectList(q.orderByAsc("created_at", "print_fact_no").last("LIMIT " + limit));
        var refs = new ArrayList<PrintFactRef>();
        rows.forEach(row -> refs.add(FoodPrintServiceImpl.ref(row)));
        if (rows.isEmpty()) return new PrintFactPage(refs, c, false);
        var last = rows.getLast();
        var next = new PrintFactCursor(c.scope(), c.sourceKind(), c.from(), c.to(),
                last.getCreatedAt().toInstant(ZoneOffset.UTC), last.getPrintFactNo());
        return new PrintFactPage(refs, next, rows.size() == limit);
    }

    @Override
    public PrintExecutionGuard executionGuard(PrintFactRef r) {
        row(r);
        return new PrintExecutionGuard(true, GuardDecision.ALLOW_HISTORICAL_RECEIPT, r.bizRevision(), false,
                "IMMUTABLE_FOOD_DOCUMENT");
    }

    private FnbPrintFact row(PrintFactRef r) {
        var row = facts.selectOne(scoped(new PrintScope(r.tenantNo(), r.entityNo(), r.storeNo()))
                .eq("print_fact_no", r.factNo()));
        if (row == null || !FoodPrintServiceImpl.ref(row).equals(r)) throw new PrintFailure("print.factNotFound");
        return row;
    }

    private static QueryWrapper<FnbPrintFact> scoped(PrintScope s) {
        return new QueryWrapper<FnbPrintFact>().eq("tenant_no", s.tenantNo()).eq("entity_no", s.entityNo())
                .eq("store_no", s.storeNo());
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
