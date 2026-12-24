package ai.neargo.shop.trade.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Preview;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundResult;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreRefundListService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店订单统一退款（订单改造 C8，调用链 §4.4）。单号放请求体。按每笔来源核对现金或渠道退款权限；
 * 凭店长授权单退刷卡的仍走 {@code /biz/store-orders/{no}/terminal-refunds}。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderRefundController {

    private final StoreOrderRefundService refunds;
    private final StoreRefundListService list;
    private final StaffOperatorPort operators;

    public BizStoreOrderRefundController(StoreOrderRefundService refunds, StoreRefundListService list,
            StaffOperatorPort operators) {
        this.refunds = refunds;
        this.list = list;
        this.operators = operators;
    }

    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/store-orders/refunds")
    public RefundResult refund(@RequestBody @Valid RefundBody body) {
        return refunds.refund(scope(true), new RefundCmd(body.storeOrderNo(), body.amountMinor(), body.reason(),
                body.requestKey(), lines(body.lines())));
    }

    /** 退之前先看还能退多少、会怎么退；只读，不占额度。{@code storeOrderNo}、{@code payOrderNo} 给一个 */
    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/store-orders/refunds/preview")
    public Preview preview(@RequestBody @Valid PreviewBody body) {
        if (body.storeOrderNo() != null) return refunds.preview(scope(false), body.storeOrderNo(), body.amountMinor(),
                lines(body.lines()));
        // 按行退要先知道是哪张单，只给支付单号的不收
        if (body.payOrderNo() == null || body.lines() != null && !body.lines().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        return refunds.previewByPayment(scope(false), body.payOrderNo(), body.amountMinor());
    }

    /** 查一笔退款的进度：{@code GET /biz/store-orders/refund?storeOrderNo=&refundNo=}，{@code refundNo} 不传取这张单最近的一笔。 */
    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/store-orders/refund")
    public RefundResult find(@Valid @ModelAttribute GetBody query) {
        return refunds.get(scope(true), query.storeOrderNo(), query.refundNo());
    }

    /** @deprecated 用 {@code GET /biz/store-orders/refund}，参数放查询串（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/store-orders/refunds/get")
    public RefundResult get(@RequestBody @Valid GetBody body) {
        return find(body);
    }

    /**
     * 本店的退款单，按发起时间倒序（TDD-Pocket只读数据补充 §7.2）。{@code state} 可给多个，取值 TO_CONFIRM、TERMINAL_REQUIRED、
     * PROCESSING、FAILED、SUCCEEDED；{@code from}、{@code to} 是门店的日期（含当天），不传 = 今天，最多跨 93 天。
     */
    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/store-order/refund/list")
    public StoreRefundListService.Page list(@RequestParam(required = false) List<String> state,
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int size) {
        var scope = scope(false);
        return list.page(scope.entityNo(), scope.storeNo(), new StoreRefundListService.Query(state, from, to, cursor, size));
    }

    private static List<LineQty> lines(List<LineBody> body) {
        return body == null ? List.of() : body.stream().map(LineBody::toLine).toList();
    }

    private Scope scope(boolean write) {
        var ctx = BizContext.current();
        if (!ctx.can(BizPerms.PAY_REFUND) && !ctx.can(BizPerms.CASH_REFUND) && !ctx.can(BizPerms.SV_REFUND)
                && !ctx.can(BizPerms.EXTERNAL_REFUND)
                && (write || !ctx.can(BizPerms.PAY_COLLECT))) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.PAY_REFUND));
        }
        String merchantNo = BizContext.requireMerchantNo();
        var user = SecurityUtils.requireUser();
        return new Scope(merchantNo, BizContext.requireStoreNo(),
                operators.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH),
                ctx.can(BizPerms.CASH_REFUND), ctx.can(BizPerms.PAY_REFUND), ctx.can(BizPerms.SV_REFUND),
                ctx.can(BizPerms.EXTERNAL_REFUND));
    }

    /** {@code lines} 给了就按行退（零售门店单、到店服务的行业单），金额由后端按行算；同时给 {@code amountMinor} 须与它一致 */
    public record RefundBody(
            @NotBlank @Size(max = 64) String storeOrderNo,
            @Positive Long amountMinor,
            @Size(max = 128) String reason,
            @NotBlank @Size(min = 8, max = 64) @Pattern(regexp = "[A-Za-z0-9_.:-]+") String requestKey,
            @Size(max = 200) List<@Valid @NotNull LineBody> lines) {
    }

    /** 退这一行的几份；行号取自 {@code preview} 返回的 {@code lines} */
    public record LineBody(@NotNull @Positive Long orderItemId, @NotNull @Positive Integer qty) {
        LineQty toLine() {
            return new LineQty(orderItemId, qty);
        }
    }

    public record PreviewBody(@Size(max = 64) String storeOrderNo, @Size(max = 64) String payOrderNo,
            @Positive Long amountMinor, @Size(max = 200) List<@Valid @NotNull LineBody> lines) {
    }

    public record GetBody(
            @NotBlank @Size(max = 64) String storeOrderNo,
            @Size(max = 32) String refundNo) {
    }
}
