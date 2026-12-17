package ai.neargo.shop.trade.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.OrderPageQueryService.OpsDetail;
import ai.neargo.shop.trade.service.OrderPageQueryService.OpsPage;
import ai.neargo.shop.trade.service.OrderPageQueryService.Query;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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
 * 门店订单（业务单、快捷支付、堂食批次）的运营端查询，支付运营端「门店订单」页用（订单领域 G4、G7、G8）：列表按类型、收款入口筛，
 * 详情带每次收款尝试、收款流水、退款和完整的状态流水。只读；订单按登录人的数据域给。
 */
@Profile("ops")
@RestController
@Validated
public class OpsStoreOrderController {

    private static final String NO = "[A-Za-z0-9_.:-]{0,100}";

    private final OrderPageQueryService orders;

    public OpsStoreOrderController(OrderPageQueryService orders) {
        this.orders = orders;
    }

    /** 参数取值见 {@link Query}；{@code keyword}：订单号、支付单号，选了门店再认本地单号（都要完整） */
    @GetMapping("/ops/store-orders")
    @PreAuthorize("@perm.can('" + Perms.PAY_ORDER_VIEW + "')")
    public OpsPage list(@RequestParam(required = false) String merchantNo, @RequestParam(required = false) String storeNo,
            @RequestParam(required = false) List<String> payState, @RequestParam(required = false) List<String> orderKind,
            @RequestParam(required = false) List<String> entry,
            @RequestParam(required = false) @Pattern(regexp = NO) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.opsPage(blank(merchantNo), blank(storeNo), new Query(null, payState, null, from, to, null, blank(cursor),
                size, orderKind, entry, blank(keyword)));
    }

    public record DetailReq(@NotBlank @Size(max = 100) String storeOrderNo) {
    }

    @PostMapping("/ops/store-order/detail")
    @PreAuthorize("@perm.can('" + Perms.PAY_ORDER_VIEW + "')")
    public OpsDetail detail(@Valid @RequestBody DetailReq req) {
        return orders.opsDetail(req.storeOrderNo());
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
