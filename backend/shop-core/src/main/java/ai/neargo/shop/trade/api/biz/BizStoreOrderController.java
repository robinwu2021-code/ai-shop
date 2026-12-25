package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.policy.CancelReasons;
import ai.neargo.shop.trade.service.CollectOutcomeService.OrderNow;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.BuyerCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.FillCmd;
import ai.neargo.shop.trade.service.StoreOrderService.FillLineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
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
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.time.OffsetDateTime;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 门店零售单（TDD-统一订单与开票资料 P1 / P2）：POS 建单、看单与开票准备度、补开票资料、取消未付款的单。
 * 收款不在这里：现金走 {@code POST /biz/payment/offline-records}（{@code orderNo} = 子单号），收款码 / 付款链接走
 * {@code POST /biz/payment/collection}（{@code bizNo} = 子单号），加总付清后本单转已付（P2）。
 *
 * <p><b>入参不收 storeNo / merchantNo / operator</b>：门店与主体取 {@link BizContext}，操作人取登录态 ——
 * 与 {@code BizOfflineRecordController} 同一条规矩。改价与零税率 / 免税两项附加权限在这里从当前门店角色读出，
 * 交给服务按「这一行要不要」判，不在端点上一刀切（成交价等于商品价的单不需要改价权限）。
 *
 * <p>补开票资料用 {@code biz:invoice:issue}：它是开票前的一步（结账页或事后开票页「补完再开」），
 * 能开票的人就该能补；店员默认有。取消用建单码：收银员自己建错的未付款单自己撤。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderController {
    private static final String TAX_TYPE = "TAXABLE|ZERO_RATED|EXEMPT";
    private static final String BUYER_TYPE = "CONSUMER|COMPANY|CARRIER|DONATE";

    /** 并存期开关的取值：{@code DENY} = 这个端点不再收端上算的优惠，柜台改走先试算、带报价号建单 */
    static final String CLIENT_DISCOUNT_DENY = "DENY";

    private final StoreOrderService orders;
    private final CounterOperator operator;
    /**
     * 旧写法（端上把优惠金额放进 {@code adjustments}）还收不收（TDD-零售柜台服务端算价 §2.7）。默认 {@code ALLOW}，
     * 行为与之前一样；Pocket 全量切到报价后改成 {@code DENY}。只管这一个端点：离线补传、行业结帐不走这里。
     */
    private final String clientDiscount;

    public BizStoreOrderController(StoreOrderService orders, CounterOperator operator,
            @Value("${shop.retail.counter.client-discount:ALLOW}")
                    String clientDiscount) {
        this.orders = orders;
        this.operator = operator;
        this.clientDiscount = clientDiscount;
    }

    /** 建单；端上单号门店内唯一，离线补传同号返回原单。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/store-orders")
    public StoreSaleView create(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestBody @Valid CreateBody body) {
        if (CLIENT_DISCOUNT_DENY.equals(clientDiscount) && body.adjustments() != null && !body.adjustments().isEmpty())
            throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.BAD_REQUEST,
                    java.util.Map.of("reason", "QUOTE_REQUIRED"));
        return orders.create(scope(), new CreateCmd(key, body.clientOrderNo(), body.channel(), body.currency(),
                body.lines().stream().map(l -> new LineCmd(l.kind(), l.skuNo(), l.quantity(), l.unitPriceMinor(),
                        l.name(), l.taxType(), l.storeItemNo())).toList(),
                body.adjustments() == null ? List.of() : body.adjustments().stream()
                        .map(a -> new AdjustmentCmd(a.kind(), a.name(), a.amountMinor(), a.activityNo())).toList(),
                body.invoice() == null || body.invoice().buyer() == null ? null : buyer(body.invoice().buyer()),
                body.invoice() == null ? null : body.invoice().timing(), body.activityFactsVersion(),
                body.member() == null ? null : body.member().memberNo(), body.replacesStoreOrderNo(),
                new StoreOrderService.Source(null, null, body.orderKind()), body.remark()));
    }

    /** 收银机断网时卖的单补进来，只记账；收款随后走 {@code POST /biz/payment/offline-records}。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @PostMapping("/biz/store-orders/offline-import")
    public StoreOrderService.OfflineImportResult importOffline(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestBody @Valid OfflineImportBody body) {
        var scope = scope();
        if (body.entityNo() != null && !body.entityNo().equals(scope.entityNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        boolean quickPay = "PAY".equals(body.trade()) && body.lines().stream().allMatch(l -> l.skuNo() == null);
        return orders.importOffline(scope, new StoreOrderService.OfflineImportCmd(key, body.clientOrderNo(), body.localNo(),
                body.deviceId(), body.staffId(), body.orderedAt().toInstant(), body.currency(), body.totalMinor(),
                body.memberNo(), quickPay, body.tableCode(), body.lines().stream().map(l -> new StoreOrderService.OfflineLine(l.skuNo(),
                        l.name(), l.qty(), l.unitPriceMinor(), l.discountMinor(), l.gift(), l.taxType())).toList()));
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/store-orders/{storeOrderNo}")
    public StoreSaleView get(@PathVariable @Size(max = 64) String storeOrderNo) {
        return orders.get(scope(), storeOrderNo);
    }

    /**
     * 按建单时的端上单号查建成了没有（TDD-收银读端补字段与小修 §2.17）：收银机送出建单后没收到回应时用，只读。
     * 没有是正常的回答，不报错。能看单或能建单的都能查：收银员只有建单权限。
     */
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_VIEW + "','" + BizPerms.ORDER_CREATE + "')")
    @GetMapping("/biz/store-order/outcome")
    public CreateOutcome outcome(
            @RequestParam @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String clientOrderNo) {
        return orders.byClientOrderNo(scope(), clientOrderNo)
                .map(o -> new CreateOutcome(CreateState.CREATED, OrderNow.of(o)))
                .orElseGet(() -> new CreateOutcome(CreateState.NOT_CREATED, null));
    }

    /** 建成了；此刻没有（迟到的建单请求仍可能到） */
    public enum CreateState { CREATED, NOT_CREATED }

    /** @param order 单现在的样子；没建成为空 */
    public record CreateOutcome(CreateState state, OrderNow order) {}

    /** 补开票资料：只能补空着的项目，补过即冻结，开票后锁死。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PutMapping("/biz/store-orders/{storeOrderNo}/invoice-data")
    public StoreSaleView fillInvoiceData(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @PathVariable @Size(max = 64) String storeOrderNo, @RequestBody @Valid FillBody body) {
        return orders.fillInvoiceData(scope(), storeOrderNo, new FillCmd(key,
                body.lines() == null ? List.of() : body.lines().stream()
                        .map(l -> new FillLineCmd(l.lineNo(), l.name(), l.taxType(), l.storeItemNo())).toList(),
                body.buyer() == null ? null : buyer(body.buyer()), body.reason()));
    }

    /** 取消未付款的单。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/store-orders/{storeOrderNo}/cancel")
    public StoreSaleView cancel(@PathVariable @Size(max = 64) String storeOrderNo,
            @RequestBody(required = false) @Valid CancelBody body) {
        return orders.cancel(scope(), storeOrderNo, body == null ? null : body.reason());
    }

    private Scope scope() {
        var context = BizContext.current();
        return new Scope(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), operator.currentNo(),
                context.can(BizPerms.ORDER_REPRICE), context.can(BizPerms.INVOICE_TAX_OVERRIDE));
    }

    private static BuyerCmd buyer(BuyerBody b) {
        return new BuyerCmd(b.type(), b.taxId(), b.name(), b.carrierType(), b.carrierId(), b.donateCode());
    }

    /**
     * 建单请求体（与 POS 契约同形，TDD §2）。{@code member}：会员号记到订单上；
     * {@code orderKind} 不传 = {@code NORMAL}，{@code QUICK_PAY} 只收自订行；
     * {@code invoice.timing} 存在订单上，覆盖门店开票时机（P2）。
     */
    public record CreateBody(
            @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String clientOrderNo,
            @NotNull @Pattern(regexp = "POS") String channel,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid LineBody> lines,
            @Size(max = 20) List<@NotNull @Valid AdjustmentBody> adjustments,
            @Valid MemberBody member,
            @Valid InvoiceBody invoice, @Min(1) @Max(1) Integer activityFactsVersion,
            // 22 号 D2：保留原单另开新单时带原门店订单号（OS）
            @Pattern(regexp = "[A-Z0-9]{2,32}") String replacesStoreOrderNo,
            @Pattern(regexp = "NORMAL|QUICK_PAY") String orderKind,
            @Size(max = 255) String remark) {}

    /**
     * SKU 行要 skuNo，品名 / 课税别以商品资料为准（送了也不用）；自订行不收 skuNo，品名 / 课税别可空（= 待补，
     * 课税别先取门店默认）。{@code storeItemNo}（门店常用品项）只给自订行，且不与 name / taxType 同送。
     */
    public record LineBody(
            @NotNull @Pattern(regexp = "SKU|CUSTOM") String kind,
            @Size(max = 64) String skuNo,
            @Min(1) @Max(9999) int quantity,
            @JsonProperty(required = true) @JsonDeserialize(using = MinorAmountDeserializer.class)
                    @PositiveOrZero @Max(99_999_999_999L) long unitPriceMinor,
            @Size(max = 256) String name,
            @Pattern(regexp = TAX_TYPE) String taxType,
            @Size(max = 64) String storeItemNo) {
        @AssertTrue(message = "SKU line requires skuNo; custom line takes none")
        public boolean isShapeValid() {
            return "SKU".equals(kind) ? skuNo != null && !skuNo.isBlank() : skuNo == null;
        }

        @AssertTrue(message = "storeItemNo is for custom lines and excludes name / taxType")
        public boolean isStoreItemValid() {
            return storeItemNo == null || "CUSTOM".equals(kind) && name == null && taxType == null;
        }
    }

    public record AdjustmentBody(
            @NotNull @Pattern(regexp = "DISCOUNT|ACTIVITY") String kind,
            @Size(max = 64) String name,
            @JsonProperty(required = true) @Max(0) @Min(-99_999_999_999L) long amountMinor,
            @Size(min = 1, max = 64) String activityNo) {
        @AssertTrue public boolean isActivityValid() {
            return "ACTIVITY".equals(kind) ? activityNo != null && !activityNo.isBlank() && amountMinor < 0 : activityNo == null;
        }
    }

    /**
     * 离线单；班次等收银机自用的字段收下不存。{@code trade=PAY} 是只输金额的快捷支付；
     * {@code trade=DINE} 且 {@code sourceRef=T-桌号} 是整桌收款，记到那桌的结帐单上。
     */
    public record OfflineImportBody(
            @NotNull @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String clientOrderNo,
            @NotBlank @Size(max = 64) String localNo,
            @NotBlank @Size(max = 64) String deviceId,
            @NotBlank @Size(max = 64) String staffId,
            @NotNull OffsetDateTime orderedAt,
            @Size(max = 16) String trade,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            @Positive @Max(99_999_999_999L) long totalMinor,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OfflineLineBody> lines,
            @Size(max = 64) String entityNo,
            @Size(max = 64) String memberNo,
            @Size(max = 64) String sourceRef,
            @Pattern(regexp = "OFFLINE") String source) {
        String tableCode() {
            return "DINE".equals(trade) && sourceRef != null && sourceRef.startsWith("T-") && sourceRef.length() > 2
                    ? sourceRef.substring(2) : null;
        }
    }

    public record OfflineLineBody(
            @Size(min = 1, max = 64) String skuNo,
            @Size(max = 256) String name,
            @Min(1) @Max(9999) int qty,
            @PositiveOrZero @Max(99_999_999_999L) long unitPriceMinor,
            @PositiveOrZero @Max(99_999_999_999L) long discountMinor,
            boolean gift,
            @Pattern(regexp = TAX_TYPE) String taxType) {}

    public record MemberBody(@Size(max = 64) String memberNo) {}

    public record InvoiceBody(@Valid BuyerBody buyer, @Pattern(regexp = "ON_PAID|MANUAL|LATER") String timing) {}

    public record BuyerBody(
            @NotNull @Pattern(regexp = BUYER_TYPE) String type,
            @Size(max = 32) String taxId,
            @Size(max = 60) String name,
            @Size(max = 16) String carrierType,
            @Size(max = 64) String carrierId,
            @Size(max = 16) String donateCode) {}

    public record FillBody(
            @Size(max = 200) List<@NotNull @Valid FillLineBody> lines,
            @Valid BuyerBody buyer,
            @Size(max = 100) String reason) {}

    /** {@code storeItemNo}：用门店常用品项补品名与课税别，不与 name / taxType 同送。 */
    public record FillLineBody(
            @Min(1) int lineNo,
            @Size(min = 1, max = 256) String name,
            @Pattern(regexp = TAX_TYPE) String taxType,
            @Size(max = 32) String storeItemNo) {
        @AssertTrue(message = "storeItemNo excludes name / taxType")
        public boolean isStoreItemValid() {
            return storeItemNo == null || name == null && taxType == null;
        }
    }

    public record CancelBody(@Size(max = CancelReasons.MAX) String reason) {}
}
