package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.api.biz.BizHoldController.Claim;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.InvoiceBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.MemberBody;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.LineCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.ManualCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderLine;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteView;
import ai.neargo.shop.trade.service.StoreOrderService.BuyerCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import ai.neargo.shop.trade.support.CounterOperator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 零售柜台服务端算价（TDD-零售柜台服务端算价）：先试算、再带报价号建单。优惠金额端上不送，服务端按门店现价、
 * 活动、券、人工优惠算好存成报价；建单只认报价号。
 *
 * <p>三个端点都用建单码 {@code biz:order:create}（能建单的人就能试算）。改价与整单人工优惠另要
 * {@code biz:order:reprice}，由服务按「这一单要不要」判，与旧建单端点同一规矩。门店与主体取 {@link BizContext}。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderQuoteController {
    private static final String TAX_TYPE = "TAXABLE|ZERO_RATED|EXEMPT";
    private static final String NO = "[A-Za-z0-9_.:-]{1,64}";

    private final CounterQuoteService quotes;
    private final CounterOperator operator;

    public BizStoreOrderQuoteController(CounterQuoteService quotes, CounterOperator operator) {
        this.quotes = quotes;
        this.operator = operator;
    }

    /** 试算：只读，不占券、不扣活动额度、不锁库存。同一端上单号再试算，上一张报价作废。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @PostMapping("/biz/store-order/quote/create")
    public QuoteView quote(@RequestBody @Valid QuoteBody body) {
        return quotes.create(scope(), new QuoteCmd(body.clientOrderNo(), body.currency(),
                body.lines() == null ? null : body.lines().stream().map(l -> new LineCmd(l.kind(), l.skuNo(),
                        l.quantity(), l.unitPriceMinor(), l.name(), l.taxType(), l.storeItemNo())).toList(),
                body.member() == null ? null : body.member().memberNo(),
                body.activity() == null ? null : body.activity().mode(),
                body.activity() == null ? null : body.activity().activityNos(),
                body.couponNos() == null || body.couponNos().isEmpty() ? null : body.couponNos().getFirst(),
                body.manual() == null ? null : new ManualCmd(body.manual().kind(), body.manual().amountMinor(),
                        body.manual().payableRateBp(), body.manual().reason()),
                body.hold() == null ? null : new HoldCmd(body.hold().holdNo(), body.hold().token())));
    }

    /** 本店的一张报价（状态、有效期、明细）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @GetMapping("/biz/store-order/quote/get")
    public QuoteView get(@Valid @ModelAttribute QuoteQuery query) {
        return quotes.get(scope(), query.quoteNo());
    }

    /**
     * 确认报价并建单：金额与优惠取报价，{@code lines} 只用来核对购物车没变。同一张报价重送返回原单。
     * 不叫 {@code /biz/store-order/create}：那是旧建单端点 {@code POST /biz/store-orders} 改名后的目标地址（零售接口改名对照 D11）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @PostMapping("/biz/store-order/quote/confirm")
    public StoreSaleView confirm(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestBody @Valid OrderBody body) {
        var buyer = body.invoice() == null ? null : body.invoice().buyer();
        return quotes.createOrder(scope(), new OrderCmd(key, body.quoteNo(), body.confirmationDigest(),
                body.clientOrderNo(), body.lines().stream().map(l -> new OrderLine(l.kind(), l.skuNo(), l.quantity(),
                        l.unitPriceMinor())).toList(),
                buyer == null ? null : new BuyerCmd(buyer.type(), buyer.taxId(), buyer.name(), buyer.carrierType(),
                        buyer.carrierId(), buyer.donateCode()),
                body.invoice() == null ? null : body.invoice().timing(), body.replacesStoreOrderNo(), body.remark()));
    }

    private Scope scope() {
        var context = BizContext.current();
        return new Scope(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), operator.currentNo(),
                context.can(BizPerms.ORDER_REPRICE), context.can(BizPerms.INVOICE_TAX_OVERRIDE));
    }

    /**
     * @param lines     与 {@code hold} 二选一
     * @param hold      认领到的挂单与认领令牌：行由服务端从挂单取，按门店现价算（TDD-挂单认领按报价建单）
     * @param couponNos 顾客持有的券（至多一张），须同时给 {@code member}
     * @param activity  不送 = 自动带出本店进行中的活动
     */
    public record QuoteBody(
            @NotBlank @Pattern(regexp = NO) String clientOrderNo,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            @Size(min = 1, max = 200) List<@NotNull @Valid QuoteLineBody> lines,
            @Valid MemberBody member,
            @Valid ActivityBody activity,
            @Size(max = 1) List<@NotBlank @Size(max = 64) String> couponNos,
            @Valid ManualBody manual,
            @Valid Claim hold) {
        @AssertTrue(message = "exactly one of lines and hold")
        public boolean isSourceValid() {
            return (lines == null) != (hold == null);
        }

        @AssertTrue(message = "coupon requires member")
        public boolean isCouponValid() {
            return couponNos == null || couponNos.isEmpty() || member != null && member.memberNo() != null;
        }
    }

    /** SKU 行的 {@code unitPriceMinor} 不送 = 门店现价；自订行必送。其余与建单的行同形。 */
    public record QuoteLineBody(
            @NotNull @Pattern(regexp = "SKU|CUSTOM") String kind,
            @Size(max = 64) String skuNo,
            @Min(1) @Max(9999) int quantity,
            @JsonDeserialize(using = MinorAmountDeserializer.class) @PositiveOrZero @Max(99_999_999_999L)
                    Long unitPriceMinor,
            @Size(max = 256) String name,
            @Pattern(regexp = TAX_TYPE) String taxType,
            @Size(max = 64) String storeItemNo) {
        @AssertTrue(message = "SKU line requires skuNo; custom line takes none and requires unitPriceMinor")
        public boolean isShapeValid() {
            return "SKU".equals(kind) ? skuNo != null && !skuNo.isBlank() : skuNo == null && unitPriceMinor != null;
        }

        @AssertTrue(message = "storeItemNo is for custom lines and excludes name / taxType")
        public boolean isStoreItemValid() {
            return storeItemNo == null || "CUSTOM".equals(kind) && name == null && taxType == null;
        }
    }

    public record ActivityBody(
            @Pattern(regexp = "AUTO|EXPLICIT|NONE") String mode,
            @Size(max = 20) List<@NotBlank @Size(max = 64) String> activityNos) {}

    /** {@code AMOUNT} 给 {@code amountMinor}（减多少）；{@code PERCENT} 给 {@code payableRateBp}（实付万分比，九折 9000）。 */
    public record ManualBody(
            @NotNull @Pattern(regexp = "AMOUNT|PERCENT") String kind,
            @Min(1) @Max(99_999_999_999L) Long amountMinor,
            @Min(0) @Max(9_999) Integer payableRateBp,
            @Size(max = 64) String reason) {
        @AssertTrue(message = "AMOUNT takes amountMinor; PERCENT takes payableRateBp")
        public boolean isShapeValid() {
            return "AMOUNT".equals(kind) ? amountMinor != null && payableRateBp == null
                    : payableRateBp != null && amountMinor == null;
        }
    }

    public record QuoteQuery(@NotBlank @Pattern(regexp = "[A-Za-z0-9]{1,32}") String quoteNo) {}

    public record OrderBody(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9]{1,32}") String quoteNo,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String confirmationDigest,
            @NotBlank @Pattern(regexp = NO) String clientOrderNo,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OrderLineBody> lines,
            @Valid InvoiceBody invoice,
            @Pattern(regexp = "[A-Z0-9]{2,32}") String replacesStoreOrderNo,
            @Size(max = 255) String remark) {}

    public record OrderLineBody(
            @NotNull @Pattern(regexp = "SKU|CUSTOM") String kind,
            @Size(max = 64) String skuNo,
            @Min(1) @Max(9999) int quantity,
            @JsonProperty(required = true) @JsonDeserialize(using = MinorAmountDeserializer.class)
                    @PositiveOrZero @Max(99_999_999_999L) long unitPriceMinor) {}
}
