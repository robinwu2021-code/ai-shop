package ai.neargo.shop.food.event;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.svc.client.ServiceCallException;

import tools.jackson.databind.ObjectMapper;

/**
 * 改单一侧收厨房的「停做」：缺货的那一份自动生成一张待批准的退菜，不靠店员记得去补。
 *
 * <p>厨房只写自己的表、发事件，不直接写退菜单（一个事务只写一个模块的表）。同一个事件投几次只生成一张。
 */
public class ShortageReturnConsumer implements OutboxHandler {
    private final BusinessReturnService returns;
    private final ObjectMapper json;

    public ShortageReturnConsumer(BusinessReturnService returns, ObjectMapper json) {
        this.returns = returns;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return FoodOutboxRouting.SHORTAGE_RETURN_HANDLER;
    }

    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return "DINING_SERVICE_EVENT".equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        if (!supports(event.eventType())) throw new IllegalArgumentException("Unexpected kitchen service event");
        var fact = json.readValue(event.payload(), DiningServiceEvent.class);
        if (!"VOID".equals(fact.action())) return DeliveryResult.sent();
        try {
            returns.shortage(new ShortageFact(fact.entityNo(), fact.storeNo(), fact.actorNo(), fact.batchNo(),
                    fact.taskNo(), fact.eventNo(), fact.qty(), fact.reason()));
            return DeliveryResult.sent();
        } catch (ServiceCallException failure) {
            throw retry(failure);
        } catch (BizException failure) {
            // 正在结帐时改不了单：等它结完或退回来再试
            if (failure.errorCode() == ErrorCode.CONFLICT) throw retry(failure);
            throw failure;
        }
    }

    private static RetryableOutboxException retry(RuntimeException cause) {
        var retry = new RetryableOutboxException("Shortage return not recorded yet");
        retry.initCause(cause);
        return retry;
    }
}
