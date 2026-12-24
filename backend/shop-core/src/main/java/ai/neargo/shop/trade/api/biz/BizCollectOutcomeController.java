package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.trade.service.CollectOutcomeService;
import ai.neargo.shop.trade.service.CollectOutcomeService.Outcome;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 收银机按收款键查「这笔有没有记上」（TDD-收银读端补字段与小修 §2.15）。能收款的人就能查，门店取当前所选。 */
@Profile("api")
@RestController
@Validated
public class BizCollectOutcomeController {

    private final CollectOutcomeService outcomes;
    private final CounterOperator operator;

    public BizCollectOutcomeController(CollectOutcomeService outcomes, CounterOperator operator) {
        this.outcomes = outcomes;
        this.operator = operator;
    }

    /** {@code idempotencyKey} 就是记账时 {@code Idempotency-Key} 头里的那把键 */
    @PreAuthorize("@perm.canAnyBiz('pay:cash:receive', 'mch:pay:offline:record')")
    @GetMapping("/biz/offline-record/outcome")
    public Outcome outcome(
            @RequestParam @NotBlank @Size(max = 128) String idempotencyKey,
            @RequestParam(required = false) @Size(min = 1, max = 64) String storeOrderNo) {
        return outcomes.outcome(new Scope(BizContext.current().requireMerchantNo(), BizContext.requireStoreNo(),
                operator.currentNo()), idempotencyKey, storeOrderNo);
    }
}
