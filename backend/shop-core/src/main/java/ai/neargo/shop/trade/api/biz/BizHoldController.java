package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldService.Item;
import ai.neargo.shop.trade.service.PosHoldService.Receipt;
import ai.neargo.shop.trade.service.PosHoldService.Ticket;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@Profile("api")
@RestController
public class BizHoldController {
    private final PosHoldService holds;
    private final CounterOperator operator;

    public BizHoldController(PosHoldService holds, CounterOperator operator) {
        this.holds = holds;
        this.operator = operator;
    }

    private Counter counter() {
        return new Counter(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), operator.currentNo());
    }

    public record Product(@NotBlank @Size(max = 64) String skuNo, @Min(1) @Max(9999) int quantity,
                          @Min(1) @Max(99_999_999_999L) long unitPriceMinor) {}
    public record Park(@NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
                       @NotEmpty @Size(max = 200) List<@NotNull @Valid Product> items) {}
    public record Claim(@NotBlank @Size(max = 40) String holdNo, @NotBlank @Size(min = 16, max = 100) String token) {}
    public record Cash(@NotNull @Valid Claim claim, @Min(1) long amountMinor, @NotBlank String currency) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/register/holds")
    public Ticket park(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
                       @Valid @RequestBody Park body) {
        return holds.park(counter(), key, body.currency(), body.items().stream()
                .map(p -> new Item(p.skuNo(), p.quantity(), p.unitPriceMinor())).toList());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/register/holds")
    public List<Ticket> list() {
        return holds.list(counter());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/register/hold-claims")
    public Ticket claim(@Valid @RequestBody Claim body) {
        return holds.claim(counter(), body.holdNo(), body.token());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/register/hold-releases")
    public void release(@Valid @RequestBody Claim body) {
        holds.release(counter(), body.holdNo(), body.token());
    }

    /** 旧路：只收现金、带不了优惠。新接的认领后带挂单试算（{@link BizStoreOrderQuoteController}），再走普通收款 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/register/hold-payments")
    public Receipt pay(@Valid @RequestBody Cash body) {
        return holds.pay(counter(), body.claim().holdNo(), body.claim().token(), body.amountMinor(), body.currency());
    }
}
