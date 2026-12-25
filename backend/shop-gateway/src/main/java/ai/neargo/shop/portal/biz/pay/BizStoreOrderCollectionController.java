package ai.neargo.shop.portal.biz.pay;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.paybridge.StoreOrderCollectionService;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店订单出码 / 付款链接（订单改造 C4）：请求体带门店订单号 {@code OS…}。应答与「＋收款」
 * {@code /biz/payment/collection} 同形（payOrderNo、令牌、链接、过期时间）。门店取 {@link BizContext}，权限同收银台
 * {@code mch:pay:collect}。
 *
 * <p>同一个 {@code requestKey} 重放回同一张收款单（换发令牌、旧码失效）；同单换一组码用新的 {@code requestKey}，旧码作废。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderCollectionController {

    private final StoreOrderCollectionService collections;
    private final CounterOperator operator;

    public BizStoreOrderCollectionController(StoreOrderCollectionService collections, CounterOperator operator) {
        this.collections = collections;
        this.operator = operator;
    }

    /**
     * @param amountMinor   可空 = 应付减已收；给了必须相等，否则 {@code STORE_ORDER_AMOUNT_EXCEEDS_DUE}
     * @param expireMinutes 可空 = 15；上限按 near-pay 配置
     * @param splitShareNo  可空；按份收款时给分帐份额编号，应收改为这一份还没收的（餐饮点餐 M9 步骤 6）
     */
    public record CreateBody(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String storeOrderNo,
            @NotBlank @Pattern(regexp = "QR|LINK") String presentAs,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{8,64}") String requestKey,
            @Positive Long amountMinor,
            @Min(1) @Max(1440) Integer expireMinutes,
            @Pattern(regexp = "[A-Za-z0-9]{1,32}") String splitShareNo) {
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/store-orders/collections")
    public StoreOrderCollectionService.Collection create(@RequestBody @Valid CreateBody body) {
        return collections.collection(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                operator.currentNo(),
                new StoreOrderCollectionService.Create(body.storeOrderNo(), body.presentAs(), body.requestKey(),
                        body.amountMinor(), body.expireMinutes(), body.splitShareNo()), null);
    }
}
