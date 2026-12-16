package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 一桌后付的帐单（只读）：这桌已受理的后付批次各自在核心的应收。收款在结帐建的门店订单上（订单改造 V2）。
 */
public class DiningTenderServiceImpl implements DiningTenderService {
    private final OrderBatchMapper batches;
    private final CoreOrderBindingMapper bindings;
    private final Supplier<IndustryOrderPort> orders;

    public DiningTenderServiceImpl(OrderBatchMapper batches, CoreOrderBindingMapper bindings,
            Supplier<IndustryOrderPort> orders) {
        this.batches = batches;
        this.bindings = bindings;
        this.orders = orders;
    }

    private record Root(FnbOrderBatch batch, FnbCoreOrderBinding binding) { }

    @Override
    public CheckTenderVO staffTender(String entity, String store, String actor, String checkNo) {
        outside();
        keys(entity, store, actor, checkNo);
        var owner = orders();
        var lines = new ArrayList<CheckTenderVO.Order>();
        String currency = null;
        long due = 0;
        long paid = 0;
        for (var root : roots(entity, store, checkNo)) {
            var actual = owner.getForStore(scope(entity, store), actor, root.binding().getPaymentRootNo());
            requireSame(root, actual);
            if (currency != null && !currency.equals(actual.currency())) throw conflict();
            currency = actual.currency();
            long amount = receivable(actual);
            if ("PAID".equals(actual.status())) paid += amount;
            else due += amount;
            lines.add(new CheckTenderVO.Order(root.batch().getBatchNo(), actual.orderNo(), actual.subOrderNo(),
                    actual.status(), actual.currency(), amount));
        }
        boolean allPaid = !lines.isEmpty() && lines.stream().allMatch(line -> "PAID".equals(line.status()));
        return new CheckTenderVO(checkNo, currency, due, paid, allPaid, lines);
    }

    private List<Root> roots(String entity, String store, String checkNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            var accepted = batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, "MAIN")
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getStoreNo, store)
                    .eq(FnbOrderBatch::getCheckNo, checkNo)
                    .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                    .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                    .orderByAsc(FnbOrderBatch::getId));
            if (accepted.isEmpty()) return List.of();
            var bound = bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                    .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                    .eq(FnbCoreOrderBinding::getEntityNo, entity)
                    .in(FnbCoreOrderBinding::getBatchNo, accepted.stream().map(FnbOrderBatch::getBatchNo).toList())
                    .eq(FnbCoreOrderBinding::getStatus, "BOUND"));
            var result = new ArrayList<Root>();
            for (var batch : accepted) {
                var matches = bound.stream().filter(b -> batch.getBatchNo().equals(b.getBatchNo())).toList();
                if (matches.size() != 1) throw conflict();
                result.add(new Root(batch, matches.getFirst()));
            }
            return result;
        });
    }

    private static void requireSame(Root root, IndustryOrderPort.Result actual) {
        if (actual == null
                || !root.binding().getPaymentRootNo().equals(actual.orderNo())
                || !root.binding().getStoreOrderNo().equals(actual.subOrderNo())
                || actual.currency() == null
                || receivable(actual) < 0) throw conflict();
    }

    private static long receivable(IndustryOrderPort.Result actual) {
        Long amount = actual.effectiveReceivableMinor() != null ? actual.effectiveReceivableMinor() : actual.payAmountMinor();
        if (amount == null) throw conflict();
        return amount;
    }

    private IndustryOrderPort orders() {
        var owner = orders.get();
        if (owner == null) throw unsupported();
        return owner;
    }

    private static Scope scope(String entity, String store) { return new Scope("MAIN", entity, store); }

    private static void keys(String entity, String store, String actor, String checkNo) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(checkNo);
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }

    private static BizException unsupported() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }
}
