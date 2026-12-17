package ai.neargo.shop.merchant.service;

import ai.neargo.commerce.api.common.*;
import ai.neargo.shop.common.*;
import ai.neargo.shop.merchant.entity.MchStore;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

/** The two authenticated merchant create paths use this policy before inserting a new store. */
@Component
public class MerchantStoreCreation {
    public interface Session {
        ActorContext lockCreator(String quickStartOwnerNo);

        Optional<String> reserveBranch(
                ActorContext actor,
                String entity,
                StoreAdminService.CreateCommand command,
                String proposedStore);
    }

    /** The mall side of a new store. */
    public interface Mall {
        /** False only when the mall answered that this business type has no free plan on sale. */
        boolean offers(String businessType);

        /** Called once the store is committed; must not throw. */
        void created(String storeNo);
    }

    private final boolean enabled;
    private final Optional<Session> session;
    private final Optional<Mall> mall;

    public MerchantStoreCreation(
            @Value("${commerce.store-creation.enabled:false}") boolean enabled,
            Optional<Session> session,
            Optional<Mall> mall) {
        this.enabled = enabled;
        this.session = session;
        this.mall = mall;
        if (enabled && (session.isEmpty() || mall.isEmpty()))
            throw new IllegalStateException(
                    "Store creation requires commerce.enabled and the host authority");
    }

    public ActorContext actor(String expectedOwner) {
        return enabled ? session.orElseThrow().lockCreator(expectedOwner) : null;
    }

    public Optional<String> reserveBranch(
            ActorContext actor,
            String entity,
            StoreAdminService.CreateCommand cmd,
            String proposedStore) {
        if (!enabled) return Optional.empty();
        if (cmd.operationNo() == null || !cmd.operationNo().matches("[A-Za-z0-9_.:-]{1,64}"))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return session.orElseThrow().reserveBranch(actor, entity, cmd, proposedStore);
    }

    public void checkReplay(MchStore row, String type) {
        if (!enabled && row == null && type == null) return;
        if (row == null) throw BizException.of(ErrorCode.CONFLICT);
        if (!"STORE_V1".equals(row.getCommerceModel())) {
            if (type != null) throw BizException.of(ErrorCode.STORE_COMMERCE_MIGRATION_REQUIRED);
        } else if (!row.getBusinessTypeCode().equals(type))
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    public void prepare(MchStore row, ActorContext actor, String type) {
        if (!enabled) {
            if (type != null) throw BizException.of(ErrorCode.BAD_REQUEST);
            row.setCommerceModel("LEGACY");
            return;
        }
        if (actor == null || type == null || !type.matches("[A-Za-z0-9_.:-]{1,32}"))
            throw BizException.of(ErrorCode.STORE_BUSINESS_TYPE_REQUIRED);
        if (!mall.orElseThrow().offers(type)) throw BizException.of(ErrorCode.STORE_BUSINESS_TYPE_REQUIRED);
        row.setCommerceModel("STORE_V1");
        row.setBusinessTypeCode(type);
        row.setBusinessTypeChangedAt(System.currentTimeMillis());
    }

    /** The mall reads the store back from here, so it is told only after the commit. */
    public void inserted(MchStore row) {
        if (!enabled) return;
        var store = row.getStoreNo();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { mall.orElseThrow().created(store); }
        });
    }

    public void requireExplicitCreation() {
        if (enabled) throw BizException.of(ErrorCode.STORE_BUSINESS_TYPE_REQUIRED);
    }
}
