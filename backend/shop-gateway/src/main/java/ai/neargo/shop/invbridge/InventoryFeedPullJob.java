package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryRemote;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.product.legacy.LegacyStockMappers.StoreStockSyncMapper;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 远程形态：拉库存服务的事件流，把过账回写成线上可售额度（TDD-进销存独立服务与多业态 §2.29 AC-71）。
 *
 * <p>内嵌形态由 {@link InventoryWritebackConsumer} 消费平台出站表；独立服务没有出站，过账进的是按业主拉取的事件流。
 * 这里按「至少有一家店开了同步」的主体逐个拉：每条 {@code DocumentPosted} 交给
 * {@link InventoryWritebackService#onFeedDocument}（{@code sourceRef} = 事件号，重拉由写回明细去重），
 * <b>整页处理完才确认</b>这一页最后的序号。服务不可用或处理出错：这个主体停在这一页、不确认，下一轮从同一处再拉；
 * 别的主体照常。漏掉的由每晚兜底（{@link StockSyncSweepJob}）补。
 *
 * <p>只在 {@code shop.inventory.remote-stock-sync.enabled=true} 时装（AC-73，默认关）：关着时不拉也不确认，事件留在服务上。
 * 远程 + {@code stock-authority=INVENTORY}（线上下单经服务预留，§2.30）时可以打开；远程 + PLATFORM 时不要开。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
@ConditionalOnInventoryRemote
@ConditionalOnBooleanProperty("shop.inventory.remote-stock-sync.enabled")
public class InventoryFeedPullJob implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(InventoryFeedPullJob.class);
    static final String NAME = "inventory-feed-pull";
    static final String DOCUMENT_POSTED = "DocumentPosted";
    static final int PAGE = 100;
    /** 一轮每个主体最多拉几页：积压时分几轮追，不让一轮跑过锁 */
    static final int MAX_PAGES = 20;

    private final InventoryClient client;
    private final InventoryWritebackService writeback;
    private final StoreStockSyncMapper syncMapper;
    private final ObjectMapper json;
    private final JobSupport jobs;

    public InventoryFeedPullJob(InventoryClient client, InventoryWritebackService writeback,
                                StoreStockSyncMapper syncMapper, ObjectMapper json, JobSupport jobs) {
        this.client = client;
        this.writeback = writeback;
        this.syncMapper = syncMapper;
        this.json = json;
        this.jobs = jobs;
    }

    /** 每分钟：线下卖出后线上额度一分钟内跟上 */
    @Scheduled(cron = "${shop.job.inventory-feed-pull.cron:0 * * * * *}")
    @SchedulerLock(name = NAME, lockAtLeastFor = "PT5S", lockAtMostFor = "PT5M")
    public void scan() {
        jobs.run(NAME, () -> run(null).detail());
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration inventoryFeedPullDeclaration() {
        return new JobDeclaration(NAME, "库存服务事件拉取",
                "远程形态：拉库存服务的过账事件，按线上可售规则写回开了同步的门店的商城可卖。只改商城，不改库存服务",
                "shop-app", "0 * * * * *", true, 240, 300, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        List<String> entities = syncMapper.selectList(Wrappers.<PrdStoreStockSync>lambdaQuery()
                        .eq(PrdStoreStockSync::getEnabled, 1))
                .stream().map(PrdStoreStockSync::getEntityNo).distinct().toList();
        int events = 0;
        List<String> failed = new ArrayList<>();
        for (String entityNo : entities) {
            try {
                events += pull(entityNo);
            } catch (RuntimeException e) {
                // 这个主体停在未确认的那一页，下一轮重拉；不挡别的主体
                log.warn("[inv-feed] {} 拉取 / 回写失败，未确认：{}", entityNo, e.toString());
                failed.add(entityNo);
            }
        }
        String detail = "entities=" + entities.size() + " events=" + events + " failed=" + failed.size();
        return failed.isEmpty() ? JobResult.ok(detail) : JobResult.failed(detail, "ENTITY_FAILED");
    }

    /** 一个主体：从上次确认处拉，逐页处理、逐页确认。返回处理的事件数 */
    int pull(String entityNo) {
        InventoryClient.Session session = client.owner(entityNo, null, "SYSTEM");
        int n = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode list = session.events(null, PAGE).path("events");
            if (list.isEmpty()) {
                return n;
            }
            long last = 0;
            for (JsonNode e : list) {
                if (DOCUMENT_POSTED.equals(e.path("type").asString(null))) {
                    writeback.onFeedDocument(entityNo, e.path("eventId").asString(), itemRefs(e.path("payload")));
                }
                last = e.path("seq").asLong();
                n++;
            }
            session.ackEvents(last);
            if (list.size() < PAGE) {
                return n;
            }
        }
        return n;
    }

    /** 载荷是一段 JSON 字符串：{@code {docNo, docKind, itemRefs[]}} */
    private List<String> itemRefs(JsonNode payload) {
        JsonNode p = payload.isString() ? json.readTree(payload.asString()) : payload;
        List<String> out = new ArrayList<>();
        p.path("itemRefs").forEach(r -> out.add(r.asString()));
        return out;
    }
}
