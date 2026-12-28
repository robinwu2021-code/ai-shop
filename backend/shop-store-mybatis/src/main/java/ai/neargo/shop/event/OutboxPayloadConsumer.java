package ai.neargo.shop.event;

/**
 * 只消费事件标识和正文的业务处理器。发件箱行与投递状态留在事件存储层。
 */
public interface OutboxPayloadConsumer extends OutboxConsumer {

    @Override
    default void consume(SysOutbox row) {
        consumePayload(row.getEventNo(), row.getAggregateId(), row.getPayload());
    }

    /** 事件号用于幂等，聚合号用于核对正文所属的业务对象。 */
    void consumePayload(String eventNo, String aggregateId, String payload);
}
