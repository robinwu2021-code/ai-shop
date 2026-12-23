package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.InventoryProductPort.GoodsFact;
import ai.neargo.shop.spi.product.InventoryProductPort.SkuFact;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 给商家在库存服务上开账，并补投还没建成物料的商品（TDD-新商家库存开账与商品补投 §2.2、§2.3）。
 * 两个动作都可以重复做：已有的账本不动，已有物料的商品不再发事件。
 */
@Component
@ConditionalOnInventoryService
public class InventoryLedgers {

    private static final Logger log = LoggerFactory.getLogger(InventoryLedgers.class);
    private static final String ACTOR = "SYSTEM";

    private final InventoryClient client;
    private final InventoryProductPort products;
    private final MerchantQueryPort merchants;

    public InventoryLedgers(InventoryClient client, InventoryProductPort products, MerchantQueryPort merchants) {
        this.client = client;
        this.products = products;
        this.merchants = merchants;
    }

    /**
     * @param known   商城有没有这个商家
     * @param created 账本是不是这次开的
     */
    public record Opened(boolean known, boolean created) {
    }

    /**
     * 商城没有这个商家就不开（{@code known=false}）：商家号写错时，不能开出一本没人认得的账。
     * 服务不通、开不成都抛出。
     */
    public Opened open(String entityNo) {
        var merchant = merchants.find(entityNo);
        if (merchant.isEmpty()) {
            log.warn("[inv-ledger] 商城没有商家 {}，不开账", entityNo);
            return new Opened(false, false);
        }
        String name = merchant.get().merchantName();
        var opened = client.openOwner(entityNo, name == null || name.isBlank() ? entityNo : name, ACTOR);
        return new Opened(true, opened.created());
    }

    /** 记库存、但服务上还没有物料的商品，重新发一次事件。返回补投的商品数 */
    public int republishMissing(String entityNo) {
        List<GoodsFact> managed = products.managedGoods(entityNo);
        if (managed.isEmpty()) {
            return 0;
        }
        Set<String> projected = client.owner(entityNo, null, ACTOR).items().stream()
                .map(InventoryHostApi.Item::externalRef).collect(Collectors.toSet());
        List<String> missing = products.skusOfGoods(managed.stream().map(GoodsFact::goodsNo).toList()).stream()
                .filter(sku -> !projected.contains(sku.skuNo())).map(SkuFact::goodsNo).distinct().toList();
        missing.forEach(goodsNo -> products.publishModeChanged(entityNo, goodsNo, true));
        return missing.size();
    }
}
