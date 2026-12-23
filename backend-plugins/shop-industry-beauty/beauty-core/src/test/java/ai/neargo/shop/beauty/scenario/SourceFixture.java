package ai.neargo.shop.beauty.scenario;


import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.OpenWorkOrderReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

/** 真实的美业开单、身份与 MySQL；工单送审权限可控，送审过了权限可以停一下（并发用例用）。 */
abstract class SourceFixture extends ReceptionFixture {
    final String customerReference = "cr1_" + "c".repeat(43);
    boolean sourceAllowed = true;
    /** 送审通过权限判定之后、读写送审行之前。 */
    Runnable submissionAuthorized = () -> {};
    /** 有「处理售后」权限的人。 */
    Set<String> aftersaleHandlers = Set.of();

    @Override
    ApplicationContextRunner business() {
        return super.business().withInitializer(
                application ->
                        application
                                .getBeanFactory()
                                .addBeanPostProcessor(
                                        new BeanPostProcessor() {
                                            @Override
                                            public Object postProcessAfterInitialization(
                                                    Object bean, String name) {
                                                if (!(bean
                                                        instanceof
                                                        MerchantOperatorAccessPort delegate)) {
                                                    return bean;
                                                }
                                                return (MerchantOperatorAccessPort)
                                                        q -> {
                                                            outside();
                                                            boolean submitting =
                                                                    BizPerms.CHECKOUT_PREPARE.equals(
                                                                            q.permission());
                                                            if (submitting) {
                                                                submissionAuthorized.run();
                                                            }
                                                            if (submitting
                                                                    || BizPerms.ORDER_VIEW.equals(
                                                                            q.permission())) {
                                                                return allowed
                                                                        && sourceAllowed
                                                                        && !q.operatorNo()
                                                                                .equals(
                                                                                        revokedActor)
                                                                        && "E".equals(q.entityNo())
                                                                        && "S".equals(q.storeNo());
                                                            }
                                                            if (BizPerms.AFTERSALE.equals(q.permission())) {
                                                                return aftersaleHandlers.contains(q.operatorNo())
                                                                        && "E".equals(q.entityNo())
                                                                        && "S".equals(q.storeNo());
                                                            }
                                                            return delegate.allowed(q);
                                                        };
                                            }
                                        }));
    }

    /** 门店没启用定价配置：送审照旧按门店现价，别的试算接口都不该被调到。 */
    static PricingCheckoutPort pricingDisabled() {
        return (PricingCheckoutPort) Proxy.newProxyInstance(PricingCheckoutPort.class.getClassLoader(),
                new Class<?>[] {PricingCheckoutPort.class}, (proxy, method, args) -> {
                    if (!"configured".equals(method.getName())) throw new AssertionError(method.getName());
                    return false;
                });
    }

    WorkOrderVO open(ApplicationContext context, int quantity, String key) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderService.class)
                .openWorkOrder(
                        "E",
                        "S",
                        "A",
                        new OpenWorkOrderReq(
                                customerReference,
                                "S",
                                List.of(new AppointmentItemReq("SKU", quantity)),
                                null),
                        key);
    }
}
