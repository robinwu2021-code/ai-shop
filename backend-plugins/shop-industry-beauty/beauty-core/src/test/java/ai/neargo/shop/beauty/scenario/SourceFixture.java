package ai.neargo.shop.beauty.scenario;


import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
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

    /** 有没有改价权。 */
    boolean repriceAllowed;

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
                                                            if (BizPerms.ORDER_REPRICE.equals(q.permission())) {
                                                                return repriceAllowed;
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

    /** 已经开了几张：每张约在不同时段，不抢同一位技师。 */
    private int opened;

    /** 一张 {@code quantity} 项、排给 P1 的工单：顾客预约、到店、按预约开单。 */
    WorkOrderVO open(ApplicationContext context, int quantity, String key) {
        var booked = book(context, quantity, CreateMyAppointmentReq.AT_STORE, "BOOK-" + key,
                start.plusHours(2L * opened++), "P1");
        return arrive(context, booked.appointmentNo());
    }

    /** 最近一次建约的请求（同键重放用）。 */
    CreateMyAppointmentReq lastBooking;

    /** {@code personnelNo} 是顾客指定的技师；空＝不指定，由系统排。 */
    MyAppointmentVO book(ApplicationContext context, int qty, String payTiming, String key,
            java.time.OffsetDateTime at, String personnelNo) {
        login(LoginUser.consumer("USR1", "customer"));
        var service = context.getBean(AppointmentService.class);
        var preview = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                List.of(new AppointmentItemReq("SKU", qty)), at, personnelNo));
        lastBooking = new CreateMyAppointmentReq(preview.previewNo(), List.of(), null, payTiming);
        return service.createMyAppointment("USR1", lastBooking, key);
    }

    /** 前台签到并按预约开单（开单提交后到店绑定）。 */
    WorkOrderVO arrive(ApplicationContext context, String appointmentNo) {
        login(LoginUser.merchant("A", "operator"));
        long revision = sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                appointmentNo);
        var arrival = context.getBean(ReceptionService.class).checkIn("E", "S", "A", request(appointmentNo, revision),
                "ARRIVE-" + appointmentNo);
        return context.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A", appointmentNo,
                new OpenAppointmentWorkOrderReq(arrival.revision(), List.of()), "OPEN-" + appointmentNo);
    }
}
