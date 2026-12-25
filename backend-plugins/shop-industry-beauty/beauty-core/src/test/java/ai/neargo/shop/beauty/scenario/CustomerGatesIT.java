package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CustomerGatesVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.service.impl.WorkOrderQuery;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

/** 服务单详情告诉店员这家店开没开「顾客自己付」「加项要确认」（TDD-美业顾客自助付款与加项确认 §2.7，AC13；真实 MySQL）。 */
class CustomerGatesIT extends StoreSaleFixture {
    private WorkOrderVO opened(ApplicationContext context) {
        return arrive(context, book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private CustomerGatesVO gates(ApplicationContext context, WorkOrderVO opened) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", opened.workOrderNo())
                .customerGates();
    }

    private void capabilities(String json) {
        sql.update("UPDATE ind_store_policy SET capabilities=? WHERE industry_code='BEAUTY'", json);
    }

    /** 前台只有预约权限，读不了门店规则，也看得到两个开关；没发布过规则是「都没开」，不是「不知道」。 */
    @Test
    void frontDeskSeesBothSwitchesWithoutTheStorePermission() {
        business().run(context -> {
            var opened = opened(context);
            login(LoginUser.merchant("A", "operator"));
            assertThat(context.getBean(AppointmentAccess.class).can("E", "S", "A", BizPerms.STORE)).isFalse();
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(false, false));
            capabilities("[\"CUSTOMER_PAY\"]");
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(true, false));
            capabilities("[\"CHECKOUT_BENEFIT\",\"ITEM_CONFIRM\"]");
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(false, true));
            capabilities("[\"ITEM_CONFIRM\",\"CUSTOMER_PAY\"]");
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(true, true));
            sql.update("UPDATE ind_store_policy SET status='INACTIVE' WHERE industry_code='BEAUTY'");
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(false, false));
            sql.update("DELETE FROM ind_store_policy WHERE industry_code='BEAUTY'");
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(false, false));
        });
    }

    /** 写接口的回应没说开没开，和「关着」分得开。 */
    @Test
    void writesDoNotSay() {
        business().run(context -> {
            var opened = opened(context);
            customersMayPay();
            login(LoginUser.merchant("A", "operator"));
            assertThat(context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(),
                    new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", "P1", null), "ADD").customerGates())
                    .isNull();
            assertThat(gates(context, opened)).isEqualTo(new CustomerGatesVO(true, false));
        });
    }

    /** 顾客端没有这个字段；别家店、没有预约权限的读不到。 */
    @Test
    void onlyThisStoresStaffSeeThem() {
        business().run(context -> {
            var opened = opened(context);
            customersMayPay();
            login(LoginUser.consumer("USR1", "customer"));
            var mine = context.getBean(WorkOrderService.class).getMyWorkOrder("USR1", opened.workOrderNo());
            assertThat(json.writeValueAsString(mine)).contains(opened.workOrderNo())
                    .doesNotContain("customerGates", "customerPay", "itemConfirm");
            login(LoginUser.merchant("A", "operator"));
            assertThatThrownBy(() -> context.getBean(WorkOrderService.class).getWorkOrder("E", "OTHER", "A",
                    opened.workOrderNo())).isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            allowed = false;
            assertThatThrownBy(() -> gates(context, opened)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    /** 两个开关一起读：查单以外只多一条。 */
    @Test
    void costsOneQuery() {
        business().run(context -> {
            var opened = opened(context);
            var orders = context.getBean(BeautyMappers.WorkOrderMapper.class);
            int plain = queries(context, () -> context.getBean(WorkOrderQuery.class)
                    .detail(orders.selectScoped("E", "S", opened.workOrderNo())));
            assertThat(queries(context, () -> gates(context, opened))).isEqualTo(plain + 1);
        });
    }
}
