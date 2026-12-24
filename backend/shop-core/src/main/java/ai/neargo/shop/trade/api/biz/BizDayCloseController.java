package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.trade.service.DayCloseService;
import ai.neargo.shop.trade.service.DayCloseService.DayView;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 日结（TDD-班次钱箱日结上服务端 §2.5）：门店一个营业日一张日结单。
 *
 * <p>日结是门店级的：哪台收银机上做都一样，看到的是全店当天的班，所以这里不收收银机编号，
 * 也不按「看别人的班次」过滤 —— 能日结的人就该看到全店的合计。
 */
@Profile("api")
@RestController
@Validated
public class BizDayCloseController {
    private final DayCloseService days;
    private final CounterOperator operator;

    public BizDayCloseController(DayCloseService days, CounterOperator operator) {
        this.days = days;
        this.operator = operator;
    }

    public record Close(@NotNull LocalDate businessDate) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/day-close/create")
    public DayView close(@Valid @RequestBody Close body) {
        return days.close(BizCashShiftController.counter(operator), body.businessDate());
    }

    /** {@code businessDate} 不传 = 门店今天；没结时返回预览。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/day-close/get")
    public DayView get(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return days.get(BizCashShiftController.counter(operator), businessDate);
    }

    /** 不传日期 = 最近 30 天。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/day-close/list")
    public List<DayView> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return days.list(BizCashShiftController.counter(operator), from, to);
    }
}
