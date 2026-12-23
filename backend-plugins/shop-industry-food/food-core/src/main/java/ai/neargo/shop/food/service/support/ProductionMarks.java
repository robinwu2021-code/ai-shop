package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Command;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Reverse;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 每个厨房事件的扣料处理标记，记在 fnb_operation_receipt：只记处理到哪、库存单号、冲回意图，不记数量与成本。
 * {@code result_hash} 为空表示还没有结果，恢复作业据此找。
 */
public final class ProductionMarks {
    public static final String OBJECT = "PRODUCTION";
    public static final String ACTION = "CONSUME";
    /** 库存服务答复这次不用扣料。 */
    public static final String NOT_REQUIRED = "NOT_REQUIRED";
    /** 库存服务已给出最后结果。 */
    public static final Set<String> SETTLED = Set.of("CONFIRMED", "REVERSED", "DISPOSED", NOT_REQUIRED);

    /** 冲回意图；命令本身由事件重新推出，不存。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Reversal(
            String eventNo, String reason, String disposition, String reasonCode, String actorNo, String hash) {
        public Reverse command(Command original) {
            return new Reverse(original, eventNo, reason, disposition, reasonCode, actorNo);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Mark(String status, String documentNo, List<String> items, Reversal reversal) {
        public Mark to(String next, String document) {
            return new Mark(next, document == null ? documentNo : document, items, reversal);
        }

        public Mark reversing(Reversal intent) {
            return new Mark("REVERSAL_PENDING", documentNo, items, intent);
        }

        boolean finished() {
            return SETTLED.contains(status) || "BLOCKED".equals(status);
        }
    }

    private final OperationReceiptMapper receipts;
    private final ObjectMapper json;

    public ProductionMarks(OperationReceiptMapper receipts, ObjectMapper json) {
        this.receipts = receipts;
        this.json = json;
    }

    public FnbOperationReceipt find(String entity, String store, String event, boolean lock) {
        return receipts.selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, entity).eq(FnbOperationReceipt::getStoreNo, store)
                .eq(FnbOperationReceipt::getObjectType, OBJECT).eq(FnbOperationReceipt::getObjectNo, event)
                .eq(FnbOperationReceipt::getAction, ACTION).eq(FnbOperationReceipt::getRequestNo, event)
                .last(lock ? "FOR UPDATE" : ""));
    }

    public Mark read(FnbOperationReceipt row) {
        return json.readValue(row.getResultJson(), Mark.class);
    }

    /** 这家店这些事件处理到哪；没有标记的不在结果里。 */
    public Map<String, String> states(String entity, String store, Collection<String> events) {
        var states = new HashMap<String, String>();
        if (events.isEmpty()) return states;
        for (var row : receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getTenantNo, "MAIN").eq(FnbOperationReceipt::getEntityNo, entity)
                .eq(FnbOperationReceipt::getStoreNo, store).eq(FnbOperationReceipt::getObjectType, OBJECT)
                .in(FnbOperationReceipt::getObjectNo, events).eq(FnbOperationReceipt::getAction, ACTION))) {
            states.put(row.getObjectNo(), read(row).status());
        }
        return states;
    }

    public List<FnbOperationReceipt> unfinished(int limit) {
        return receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getObjectType, OBJECT).eq(FnbOperationReceipt::getAction, ACTION)
                .isNull(FnbOperationReceipt::getResultHash)
                .orderByAsc(FnbOperationReceipt::getUpdatedAt).last("LIMIT " + limit));
    }

    public FnbOperationReceipt add(ProductionUse use, String status, String document, String actor) {
        var row = new FnbOperationReceipt();
        row.setTenantNo("MAIN");
        row.setEntityNo(use.entityNo());
        row.setStoreNo(use.storeNo());
        row.setOperationNo(BizKey.next("FCON"));
        row.setObjectType(OBJECT);
        row.setObjectNo(use.eventNo());
        row.setAction(ACTION);
        row.setRequestNo(use.eventNo());
        row.setRequestHash(use.requestHash());
        var mark = new Mark(status, document,
                use.items().stream().map(ProductionUse.Item::itemRef).distinct().toList(), null);
        row.setResultJson(json.writeValueAsString(mark));
        row.setResultHash(mark.finished() ? use.requestHash() : null);
        row.setOperatorNo(actor);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setVersion(0L);
        receipts.insert(row);
        return row;
    }

    public void change(FnbOperationReceipt row, Mark mark, String actor) {
        String content = json.writeValueAsString(mark);
        String hash = mark.finished() ? row.getRequestHash() : null;
        if (receipts.update(null, Wrappers.<FnbOperationReceipt>lambdaUpdate()
                .eq(FnbOperationReceipt::getId, row.getId()).eq(FnbOperationReceipt::getVersion, row.getVersion())
                .set(FnbOperationReceipt::getResultJson, content).set(FnbOperationReceipt::getResultHash, hash)
                .set(FnbOperationReceipt::getVersion, row.getVersion() + 1)
                .set(FnbOperationReceipt::getUpdatedBy, actor)
                .set(FnbOperationReceipt::getUpdatedAt, LocalDateTime.now())) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        row.setResultJson(content);
        row.setResultHash(hash);
        row.setVersion(row.getVersion() + 1);
    }
}
