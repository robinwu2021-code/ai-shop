package ai.neargo.shop.event;

/**
 * 只需要事件类型与载荷的消费者。
 *
 * <p>{@link SysOutbox} 映射发件箱表 {@code sys_outbox}，基础能力库的事件组只准经本包访问
 * （{@code CommonTableAccessTest}）。继承这个类的消费者不用点名 {@code SysOutbox}，换库后也不会被误当成直连事件表。
 */
public abstract class PayloadOutboxConsumer implements OutboxConsumer {

    @Override
    public final void consume(SysOutbox event) {
        consume(event.getEventType(), event.getPayload());
    }

    /** 消费。抛异常表示失败，事件会留在队列里重投（通知类消费者丢一次可以接受）。 */
    protected abstract void consume(String eventType, String payload);
}
