package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FoodBusinessOperationRow;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.function.Supplier;

/** 门店命令的永久防重：回执在行业库 {@code fnb_operation_receipt}，和业务同一个行业事务。 */
public final class BusinessCommandJournal {
    private final FoodBusinessOperationsMapper mapper;
    private final ObjectMapper json;

    public BusinessCommandJournal(FoodBusinessOperationsMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public <T> T execute(
            String key,
            String command,
            String entity,
            String store,
            String actor,
            String hash,
            Class<T> type,
            Supplier<T> action) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Business command requires primary transaction");
        if (key == null || key.isBlank() || key.length() > 128)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        String keyHash = FoodCommandFingerprint.hash(key);
        // Insert claims the unique key directly. Locking an absent key first can create
        // compatible gap locks that deadlock when different commands subsequently insert.
        try {
            mapper.insertCommandReceipt(
                    entity, store, BizKey.next("FCOP"), command, keyHash, actor, hash);
        } catch (DuplicateKeyException duplicate) {
            var found = mapper.commandReceipt(entity, store, command, keyHash);
            if (found.isEmpty()) throw BizException.of(ErrorCode.CONFLICT);
            return replay(found.getFirst(), actor, hash, type);
        }
        T result = action.get();
        if (result == null) throw new IllegalStateException("Missing business receipt");
        mapper.finishCommandReceipt(json.writeValueAsString(result), entity, store, command, keyHash);
        return result;
    }

    /** 这个键之前做成过就回当时的结果，没有回空：做之前要先问别处、先核销授权的命令用。要在事务里 */
    public <T> T find(String key, String command, String entity, String store, String actor, String hash,
            Class<T> type) {
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        var found = mapper.commandReceipt(entity, store, command, FoodCommandFingerprint.hash(key));
        return found.isEmpty() ? null : replay(found.getFirst(), actor, hash, type);
    }

    private <T> T replay(FoodBusinessOperationRow row, String actor, String hash, Class<T> type) {
        if (!Objects.equals(actor, row.text("operator_no"))
                || !Objects.equals(hash, row.text("request_hash"))
                || row.text("result_json") == null) throw BizException.of(ErrorCode.CONFLICT);
        return json.readValue((String) row.text("result_json"), type);
    }
}
