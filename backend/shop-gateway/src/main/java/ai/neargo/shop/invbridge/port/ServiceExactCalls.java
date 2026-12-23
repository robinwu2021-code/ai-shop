package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.function.Function;

/**
 * 物料目录 / 精确需求计划 / 生产扣料的远程调用（TDD-进销存独立服务与多业态 §2.32）：按商家号开账本会话，
 * 商城自己的记录原样发、回执原样读回商城记录；错误码与内嵌时期同一套翻译（{@link InventoryErrors}）。
 * 服务不可用 → 抛出，不放行（Q7）。
 */
@Component
@ConditionalOnInventoryService
public class ServiceExactCalls {

    /** 审计里的操作人：餐饮 / 生产链路没有「点按钮的人」 */
    static final String ACTOR = "SYSTEM:food";

    private final ObjectProvider<InventoryClient> client;
    private final JsonMapper json;
    private final StoreLocations locations;

    public ServiceExactCalls(ObjectProvider<InventoryClient> client, JsonMapper json, StoreLocations locations) {
        this.client = client;
        this.json = json;
        this.locations = locations;
    }

    /** 要用到门店库位的调用：先保证这些门店有库位 */
    <T> T callAt(String entityNo, Collection<String> storeNos, Class<T> type,
                 Function<InventoryClient.Session, JsonNode> action) {
        return call(entityNo, type, session -> {
            storeNos.forEach(storeNo -> locations.ensure(entityNo, storeNo, ACTOR));
            return action.apply(session);
        });
    }

    <T> T call(String entityNo, Class<T> type, Function<InventoryClient.Session, JsonNode> action) {
        if (entityNo == null || entityNo.isBlank()) throw BizException.of(ErrorCode.BAD_REQUEST);
        JsonNode body;
        try {
            body = action.apply(client.getObject().owner(entityNo, null, ACTOR));
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
        try {
            return json.treeToValue(body, type);
        } catch (RuntimeException malformed) {
            // 回执读不回商城记录：当作服务出错，不猜
            throw BizException.of(ErrorCode.INTERNAL_ERROR);
        }
    }
}
