package ai.neargo.shop.event;

/** 业务侧的事件发布入口，实际投递方式由订阅及运行配置决定。 */
public interface EventPublisher {

    /** 在产生事件的业务操作中发布，事件号由发布端分配。 */
    void publish(DomainEvent event);

    /** 以来源系统的稳定事件号发布，重试时沿用原事件号。 */
    void publish(String eventNo, DomainEvent event);
}
