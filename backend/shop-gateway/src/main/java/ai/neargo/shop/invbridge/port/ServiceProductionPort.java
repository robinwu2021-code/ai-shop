package ai.neargo.shop.invbridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryProductionFacts;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import org.springframework.stereotype.Service;

/**
 * 远程形态的生产扣料（§2.32）：服务 {@code POST /production/{consume|query|reverse}}，按原始事件号幂等。
 * 本地先按同一份规范化核一遍（格式不对 400、不带计划的小数量 → 功能不可用，与内嵌同码），
 * 回执的请求摘要必须与本地算的相同 —— 不同说明两边规范化走岔了，宁可拒。
 */
@Service
@ConditionalOnInventoryService
public class ServiceProductionPort implements InventoryProductionPort {

    private final ServiceExactCalls calls;

    public ServiceProductionPort(ServiceExactCalls calls) {
        this.calls = calls;
    }

    @Override
    public Receipt consume(Command command) {
        return send("consume", command, command);
    }

    @Override
    public Receipt query(Command command) {
        return send("query", command, command);
    }

    @Override
    public Receipt reverse(Reverse command) {
        if (command == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return send("reverse", command.original(), command);
    }

    private Receipt send(String action, Command original, Object body) {
        String hash;
        try {
            hash = InventoryProductionFacts.hash(original);
            if (original.planProof() == null) InventoryProductionFacts.integerTotal(original);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        } catch (ArithmeticException unsupported) {
            throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
        }
        Receipt receipt = calls.call(original.entityNo(), Receipt.class, s -> s.production(action, body));
        if (!hash.equals(receipt.requestHash())) throw BizException.of(ErrorCode.CONFLICT);
        return receipt;
    }
}
