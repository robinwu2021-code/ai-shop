package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.service.CashShiftCodes.EntryKind;
import ai.neargo.shop.trade.service.CashShiftCodes.Reason;
import ai.neargo.shop.trade.service.CashShiftService;
import ai.neargo.shop.trade.service.CashShiftService.CloseCmd;
import ai.neargo.shop.trade.service.CashShiftService.CountCmd;
import ai.neargo.shop.trade.service.CashShiftService.CountView;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.EntryCmd;
import ai.neargo.shop.trade.service.CashShiftService.EntryView;
import ai.neargo.shop.trade.service.CashShiftService.OpenCmd;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 收银班次与钱箱（TDD-班次钱箱日结上服务端）：开班、交班、存入取出、班中点钞，以及班次查询。
 *
 * <p><b>门店、主体、操作人一律取登录上下文</b>，请求里不收：班次归谁由服务端认定，不由收银机声明。
 * 收银机编号取请求头 {@code X-Device-Id}（绑店时用的那个）；它只用来挡「一台机上两个没交的班」，
 * 不参与授权，所以自报也只限制得到调用方自己。
 *
 * <p>入口的权限码只管「能不能做这类事」；动别人的班还要「看别人的班次」，由服务按班次的当班人判，
 * 因为入口这一层还不知道班是谁的。
 */
@Profile("api")
@RestController
@Validated
public class BizCashShiftController {
    private static final long MAX = 99_999_999_999L;
    private static final String KINDS = EntryKind.PAY_IN + "|" + EntryKind.PAY_OUT;

    private final CashShiftService shifts;
    private final CounterOperator operator;

    public BizCashShiftController(CashShiftService shifts, CounterOperator operator) {
        this.shifts = shifts;
        this.operator = operator;
    }

    private Counter counter() {
        return counter(operator);
    }

    static Counter counter(CounterOperator operator) {
        BizContext ctx = BizContext.current();
        return new Counter(ctx.requireMerchantNo(), BizContext.requireStoreNo(), operator.currentNo(),
                ctx.can(BizPerms.POS_SHIFT_OTHERS));
    }

    public record Open(@NotBlank @Size(max = 64) String deviceShiftId, @NotNull @Min(0) @Max(MAX) Long openingMinor,
                       OffsetDateTime openedAt) {}

    public record Close(@NotBlank @Size(max = 32) String shiftNo, @NotNull @Min(0) @Max(MAX) Long countedMinor,
                        @Size(max = 30) Map<@NotNull @Min(1) Integer, @NotNull @Min(0) @Max(99_999) Integer> pieces,
                        @Size(max = 100) String reason, OffsetDateTime closedAt) {}

    public record Entry(@Size(min = 1, max = 32) String shiftNo, @NotNull @Pattern(regexp = KINDS) String kind,
                        @NotNull @Min(1) @Max(MAX) Long amountMinor,
                        @NotNull @Pattern(regexp = Reason.PATTERN) String reasonCode, @Size(max = 100) String note,
                        @NotBlank @Size(max = 64) String deviceEntryId, OffsetDateTime occurredAt) {}

    public record Count(@Size(min = 1, max = 32) String shiftNo, @NotNull @Min(0) @Max(MAX) Long countedMinor,
                        @Size(max = 30) Map<@NotNull @Min(1) Integer, @NotNull @Min(0) @Max(99_999) Integer> pieces,
                        @Size(max = 100) String reason) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/cash-shift/open")
    public ShiftView open(@RequestHeader("X-Device-Id") @NotBlank @Size(max = 64) String deviceNo,
                          @Valid @RequestBody Open body) {
        return shifts.open(counter(), new OpenCmd(deviceNo, body.deviceShiftId(), body.openingMinor(),
                body.openedAt() == null ? null : body.openedAt().toInstant()));
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/cash-shift/close")
    public ShiftView close(@Valid @RequestBody Close body) {
        return shifts.close(counter(), new CloseCmd(body.shiftNo(), body.countedMinor(), body.pieces(),
                body.reason(), body.closedAt() == null ? null : body.closedAt().toInstant()));
    }

    /** 本人当班中的班；没有时响应体的数据为空，不是 404。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/cash-shift/current")
    public ShiftView current() {
        return shifts.current(counter());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/cash-shift/get")
    public ShiftView get(@RequestParam @NotBlank @Size(max = 32) String shiftNo) {
        return shifts.get(counter(), shiftNo);
    }

    /** {@code businessDate} 不传 = 门店今天。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/cash-shift/list")
    public List<ShiftView> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return shifts.list(counter(), businessDate);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/cash-entry/create")
    public EntryView record(@Valid @RequestBody Entry body) {
        return shifts.record(counter(), new EntryCmd(body.shiftNo(), body.kind(), body.amountMinor(),
                body.reasonCode(), body.note(), body.deviceEntryId(),
                body.occurredAt() == null ? null : body.occurredAt().toInstant()));
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/cash-entry/list")
    public List<EntryView> entries(@RequestParam @NotBlank @Size(max = 32) String shiftNo) {
        return shifts.entries(counter(), shiftNo);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/cash-count/create")
    public CountView count(@Valid @RequestBody Count body) {
        return shifts.count(counter(), new CountCmd(body.shiftNo(), body.countedMinor(), body.pieces(),
                body.reason()));
    }
}
