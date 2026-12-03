package ai.neargo.inventory.svc;

import ai.neargo.inventory.domain.service.Caller;
import ai.neargo.inventory.domain.service.EventPublisher;
import ai.neargo.inventory.domain.service.HostStockFactsService;
import ai.neargo.inventory.domain.service.InventoryEventSink;
import ai.neargo.inventory.domain.support.InvEnums;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 过账进事件流（TDD-进销存独立服务与多业态 §2.29 AC-69）：独立服务没有平台出站表可交，单据过账后
 * 把「哪张单、动了哪几件货（宿主编号）」写进宿主拉取的事件流，宿主据此回写线上可售额度。
 *
 * <p>提交后接手（不写 {@code inv_outbox}）：服务的出站作业默认关着，写了也只会堆积。
 * 提交后交付失败只记日志，由宿主的夜间兜底同步补（AC-72）。
 */
@Component
public class DocumentPostedFeedSink implements InventoryEventSink {

    static final String EVENT_TYPE = "DocumentPosted";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HostStockFactsService facts;
    private final EventPublisher publisher;
    private final TransactionTemplate tx;

    public DocumentPostedFeedSink(HostStockFactsService facts, EventPublisher publisher,
                                  @Qualifier("invTransactionManager") PlatformTransactionManager txManager) {
        this.facts = facts;
        this.publisher = publisher;
        this.tx = new TransactionTemplate(txManager);
    }

    @Override
    public boolean takesOverAfterCommit() {
        return true;
    }

    @Override
    public boolean deliver(String eventNo, String ownerId, String eventType, String payload) {
        if (!InvEnums.EventType.DOCUMENT_POSTED.equals(eventType)) {
            return true;
        }
        JsonNode p = JSON.readTree(payload);
        String docNo = p.path("docNo").asString(null);
        if (docNo == null) {
            return true;
        }
        tx.executeWithoutResult(s -> {
            List<String> itemRefs = facts.touchedItemRefs(ownerId, docNo);
            if (itemRefs.isEmpty()) {
                return; // 没有宿主编号的物料：宿主那边没东西可写
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("docNo", docNo);
            body.put("docKind", p.path("docKind").asString(null));
            body.put("itemRefs", itemRefs);
            publisher.publish(new Caller(null, ownerId, "SYSTEM", null, null), EVENT_TYPE, "DOCUMENT", docNo, 1, body);
        });
        return true;
    }
}
