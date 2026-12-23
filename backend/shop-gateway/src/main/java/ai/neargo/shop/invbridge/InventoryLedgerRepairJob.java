package ai.neargo.shop.invbridge;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 给漏掉的老商家补开库存账、补投商品（TDD-新商家库存开账与商品补投 §2.3）。默认停用，由人在任务页点「立即执行」。
 * 新商家不用等它：建第一个商品时 {@link ServiceItemProjectionConsumer} 就开了。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
@ConditionalOnInventoryService
public class InventoryLedgerRepairJob implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(InventoryLedgerRepairJob.class);

    private final InventoryLedgers ledgers;
    private final InventoryProductPort products;

    public InventoryLedgerRepairJob(InventoryLedgers ledgers, InventoryProductPort products) {
        this.ledgers = ledgers;
        this.products = products;
    }

    @Override
    public String name() {
        return "inventory-ledger-repair";
    }

    @Bean
    public JobDeclaration inventoryLedgerRepairDeclaration() {
        return new JobDeclaration(name(), "补开库存账与补投商品",
                "给有商品、但库存服务上没有账本的商家开账，再把没建成物料的商品重新同步一次。重复执行没有副作用",
                "shop-gateway", "0 20 4 * * *", false, 600, 900, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        List<String> entities = products.entitiesWithGoods();
        int opened = 0;
        int goods = 0;
        int failed = 0;
        for (String entityNo : entities) {
            try {
                var ledger = ledgers.open(entityNo);
                if (ledger.known()) {
                    opened += ledger.created() ? 1 : 0;
                    goods += ledgers.republishMissing(entityNo);
                }
            } catch (RuntimeException e) {
                // 一个商家失败不挡别的；再点一次会从头补，已补好的不会重复
                log.warn("[inv-ledger] {} 补账失败", entityNo, e);
                failed++;
            }
        }
        String detail = "entities=" + entities.size() + " opened=" + opened + " goods=" + goods + " failed=" + failed;
        return failed == 0 ? JobResult.ok(detail) : JobResult.failed(detail, "ENTITY_FAILED");
    }
}
