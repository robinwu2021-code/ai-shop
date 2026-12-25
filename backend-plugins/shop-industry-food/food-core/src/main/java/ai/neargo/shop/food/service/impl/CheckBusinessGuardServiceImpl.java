package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.service.CheckBusinessGuardService;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Objects;

/**
 * Every writer locks the same check before touching its cart/batches. No payment state is inferred.
 */
@Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, propagation = Propagation.MANDATORY)
public class CheckBusinessGuardServiceImpl implements CheckBusinessGuardService {
    private final FoodBusinessOperationsMapper mapper;

    public CheckBusinessGuardServiceImpl(FoodBusinessOperationsMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void assertPartyMutable(String e, String store, String check) {
        assertMutable(e, store, check);
        if (mapper.activeServiceForms(e, store, check) > 0) conflict();
    }

    @Override
    public void lockBatchChecks(String e, String store, String batch) {
        var owners = mapper.checkBusinessGuardSelectOrderBatch(e, store, batch, e, store, batch);
        for (var owner : owners)
            if (owner.text("check_no") != null)
                assertMutable(e, store, (String) owner.text("check_no"));
    }

    @Override
    public void lockDishChecks(String e, String store, String batch, Collection<String> foodLineNos,
            Collection<String> portionNos) {
        for (var check : mapper.checkBusinessGuardDishChecks(e, store, batch, foodLineNos, portionNos))
            assertMutable(e, store, check);
    }

    @Override
    public void invalidateBatchShares(
            String e, String store, String batch, String actor, String reason) {
        for (var owner :
                mapper.checkBusinessGuardSelectOrderBatch(e, store, batch, e, store, batch)) {
            invalidateShares(e, store, owner.text("check_no"), actor, reason);
        }
    }

    @Override
    public void assertNoPendingChanges(String entity, String store, String check) {
        if (mapper.checkBusinessGuardPendingReturns(entity, store, check) > 0) conflict();
    }

    @Override
    public void assertMutable(String entity, String store, String check) {
        mutable(entity, store, check, true);
    }

    @Override
    public void assertMutableNow(String entity, String store, String check) {
        mutable(entity, store, check, false);
    }

    @Override
    public void assertTableChangeNow(String entity, String store, String check, boolean partyChange) {
        mutable(entity, store, check, false);
        if (partyChange && mapper.activeServiceForms(entity, store, check) > 0) conflict();
    }

    private void mutable(String entity, String store, String check, boolean lock) {
        if (check == null) return;
        var rows = lock ? mapper.checkBusinessGuardSelectCheck(entity, store, check)
                : mapper.checkBusinessGuardReadCheck(entity, store, check);
        if (rows.size() != 1) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!"OPEN".equals(rows.getFirst().text("status"))
                || !"OPEN".equals(rows.getFirst().get("service_state"))) conflict();
        if (mapper.checkBusinessGuardCountCheckFreeze(entity, store, check) > 0) conflict();
        if (mapper.checkBusinessGuardCountSettlementItem(entity, store, check) > 0)
            conflict();
    }

    @Override
    public void invalidateShares(
            String entity, String store, String check, String actor, String reason) {
        if (check == null) return;
        String explanation = "SOURCE_CHANGED:" + Objects.toString(reason, "");
        mapper.checkBusinessGuardUpdateBusinessSharePlan(
                explanation.substring(0, Math.min(explanation.length(), 255)),
                actor,
                entity,
                store,
                check);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, propagation = Propagation.REQUIRES_NEW)
    public void admitPlacement(String entity, String store, String check) {
        mutable(entity, store, check, true);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, propagation = Propagation.REQUIRES_NEW)
    public void admitTableChange(String entity, String store, String check, boolean partyChange) {
        if (partyChange) assertPartyMutable(entity, store, check);
        else assertMutable(entity, store, check);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, propagation = Propagation.REQUIRES_NEW)
    public void invalidateSharesAfterAcceptance(String entity, String store, String check, String actor) {
        if (check == null) return;
        // 只为排队：等正在建立或确认方案的事务提交，下面的作废才看得到它。
        mapper.checkBusinessGuardSelectCheck(entity, store, check);
        invalidateShares(entity, store, check, actor, "ORDER_ACCEPTED");
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}
