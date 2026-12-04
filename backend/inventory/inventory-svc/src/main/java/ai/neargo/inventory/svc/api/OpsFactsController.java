package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.service.HostOpsFactsService;
import ai.neargo.inventory.domain.service.HostOpsFactsService.Digest;
import ai.neargo.inventory.domain.service.HostOpsFactsService.HealthRow;
import ai.neargo.inventory.domain.service.HostOpsFactsService.ReportFacts;
import ai.neargo.inventory.domain.support.InvBusinessDay;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 宿主的报表事实与运营查询（TDD-进销存独立服务与多业态 §2.33 AC-33.5～AC-33.7）：
 * 远程形态下商城的报表源、运营端「进销存健康」与单商家概况从这里取数。
 */
@RestController
public class OpsFactsController {

    private static final int REPORT_ROWS_MAX = 20_000;
    private static final int HEALTH_ROWS_MAX = 500;

    private final HostOpsFactsService facts;
    private final InvBusinessDay days;

    public OpsFactsController(HostOpsFactsService facts, InvBusinessDay days) {
        this.facts = facts;
        this.days = days;
    }

    /**
     * 区间二选一：业务日 {@code fromDay..toDay}（含两端，日界按 {@link InvBusinessDay}），
     * 或宿主冻结的业务日边界 {@code [from, to)}（带切点的报表日用这个）。区间含此刻时另带当前余额。
     */
    @GetMapping("/api/inventory/v1/report-facts")
    public ReportFacts reportFacts(@RequestParam String storeRef,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDay,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDay,
                                   @RequestParam(required = false) Instant from,
                                   @RequestParam(required = false) Instant to,
                                   @RequestParam(defaultValue = "5000") int limit) {
        int rows = Math.max(1, Math.min(limit, REPORT_ROWS_MAX));
        String owner = InventoryRequestContext.principal().ownerId();
        if (from != null && to != null && from.isBefore(to)) {
            return facts.reportFacts(owner, storeRef, days.stored(from), days.stored(to), days.covers(from, to), rows);
        }
        if (fromDay != null && toDay != null && !toDay.isBefore(fromDay)) {
            LocalDate today = days.today();
            return facts.reportFacts(owner, storeRef, days.start(fromDay), days.end(toDay),
                    !today.isBefore(fromDay) && !today.isAfter(toDay), rows);
        }
        throw InventoryException.of(InventoryError.BAD_REQUEST, "range");
    }

    @GetMapping("/api/inventory/v1/digest")
    public Digest digest() {
        return facts.digest(InventoryRequestContext.principal().ownerId());
    }

    /** 系统级（只认系统凭证）：本系统全部账本里该处理的余额 */
    @GetMapping("/api/inventory/v1/system/health")
    public List<HealthRow> health(@RequestParam(required = false) String kind,
                                  @RequestParam(defaultValue = "200") int limit) {
        return facts.health(InventoryRequestContext.principal().systemCode(), kind,
                Math.max(1, Math.min(limit, HEALTH_ROWS_MAX)));
    }
}
