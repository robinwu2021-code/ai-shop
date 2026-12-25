package ai.neargo.shop.scenario;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B 端权限模型（纯计算，不起 Spring）。
 *
 * <p>守的是这套模型里最容易写错的四件事：并集、零权限默认、切店换角色、
 * 以及「店长碰不了钱」这条产品判断 —— 最后一条会被反复问，钉死它比在文档里写十遍有用。
 */
class BizPermsTest {

    @Test
    @DisplayName("★★ 多角色取并集 —— 店员 + 配送员 = 两样都能干")
    void multipleRolesUnion() {
        Set<String> both = Set.of(BizPerms.CLERK, BizPerms.COURIER);

        assertThat(BizPerms.can(both, BizPerms.ORDER_CREATE)).as("收银建单").isTrue();
        assertThat(BizPerms.can(both, BizPerms.DELIVERY_SELF)).as("配送本人任务").isTrue();
        assertThat(BizPerms.can(both, BizPerms.STOCK)).as("D-4：店员与配送员都不改库存").isFalse();

        // 并集不该凭空长出谁都没有的权限
        assertThat(BizPerms.can(both, BizPerms.GOODS)).as("两个角色都没有改价").isFalse();
        assertThat(BizPerms.can(both, BizPerms.FINANCE)).isFalse();
    }

    @Test
    @DisplayName("★★ 空角色 = 零权限，不是「默认店员」")
    void noRoleMeansNoPermission() {
        for (String code : Set.of(BizPerms.VERIFY, BizPerms.RECEIVE, BizPerms.ORDER_VIEW,
                BizPerms.STOCK, BizPerms.FINANCE)) {
            assertThat(BizPerms.can(Set.of(), code))
                    .as("认不出角色时给权限，是这类判定最坏的失败方式")
                    .isFalse();
            assertThat(BizPerms.can(null, code)).isFalse();
        }
    }

    @Test
    @DisplayName("★ 认不出的角色码不放行 —— 库里出现一个新词不能等于开门")
    void unknownRoleGrantsNothing() {
        assertThat(BizPerms.can(Set.of("SOMETHING_NEW"), BizPerms.ORDER_VIEW)).isFalse();
        // 但它与已知角色并存时，已知的那份仍然生效
        assertThat(BizPerms.can(Set.of("SOMETHING_NEW", BizPerms.CLERK), BizPerms.ORDER_CREATE)).isTrue();
    }

    @Test
    @DisplayName("★★ 店长碰不了钱、也管不了员工 —— 这两条会被反复问")
    void managerTouchesNeitherMoneyNorStaff() {
        Set<String> mgr = Set.of(BizPerms.MANAGER);

        assertThat(BizPerms.can(mgr, BizPerms.FINANCE))
                .as("店长不是主体负责人，结算账户绑的是执照")
                .isFalse();
        assertThat(BizPerms.can(mgr, BizPerms.STORE_ADMIN))
                .as("授权别人 = 扩散权限；建店停店改的是主体结构")
                .isFalse();

        // 仅订单和班次
        assertThat(BizPerms.can(mgr, BizPerms.ORDER_VIEW)).isTrue();
        assertThat(BizPerms.can(mgr, BizPerms.STORE)).isFalse();
    }

    @Test
    @DisplayName("★ 履约三档各归各：理货不核销、配送不进货、收银不兼履约")
    void fulfillmentSplitsThreeWays() {
        assertThat(BizPerms.can(Set.of(BizPerms.PICKER), BizPerms.RECEIVE)).isTrue();
        assertThat(BizPerms.can(Set.of(BizPerms.PICKER), BizPerms.VERIFY))
                .as("核销要面对顾客，理货员只对货").isFalse();
        assertThat(BizPerms.can(Set.of(BizPerms.PICKER), BizPerms.ORDER_VIEW))
                .as("分拣单本身够用且不含金额，给订单权限是多给").isFalse();

        assertThat(BizPerms.can(Set.of(BizPerms.COURIER), BizPerms.DELIVERY_SELF)).isTrue();
        assertThat(BizPerms.can(Set.of(BizPerms.COURIER), BizPerms.RECEIVE)).isFalse();

        assertThat(BizPerms.can(Set.of(BizPerms.CLERK), BizPerms.RECEIVE)).isFalse();
        assertThat(BizPerms.can(Set.of(BizPerms.CLERK), BizPerms.VERIFY)).isFalse();
    }

    @Test
    @DisplayName("★ 客服只对着顾客说话：仅评价，不碰货与钱")
    void csOnlyTalksToCustomers() {
        Set<String> cs = Set.of(BizPerms.CS);
        assertThat(BizPerms.can(cs, BizPerms.REVIEW)).isTrue();
        assertThat(BizPerms.can(cs, BizPerms.AFTERSALE)).isFalse();
        assertThat(BizPerms.can(cs, BizPerms.ORDER_VIEW)).isFalse();

        assertThat(BizPerms.can(cs, BizPerms.VERIFY)).isFalse();
        assertThat(BizPerms.can(cs, BizPerms.STOCK)).isFalse();
        assertThat(BizPerms.can(cs, BizPerms.FINANCE)).isFalse();
        assertThat(BizPerms.can(cs, BizPerms.CUSTOMER))
                .as("处理售后要的是订单历史，不是累计消费额排行")
                .isFalse();
    }

    @Test
    @DisplayName("★ 老板通配一切")
    void ownerHasEverything() {
        for (String code : Set.of(BizPerms.FINANCE, BizPerms.STORE_ADMIN, BizPerms.GOODS,
                BizPerms.VERIFY, BizPerms.CUSTOMER)) {
            assertThat(BizPerms.can(Set.of(BizPerms.OWNER), code)).isTrue();
        }
        assertThat(BizPerms.of(Set.of(BizPerms.OWNER))).containsExactly("*");
    }

    @Test
    @DisplayName("★★ 切门店要换角色 —— 同一个人可能 A 店店长、B 店店员")
    void rolesFollowCurrentStore() {
        BizContext ctx = new BizContext("M1", Set.of(), Set.of(), Set.of("ST-A", "ST-B"),
                "ST-A", false,
                Map.of("ST-A", Set.of(BizPerms.MANAGER), "ST-B", Set.of(BizPerms.CLERK)),
                // 权限码由解析器从 mch_role_point 查好；这里用预置基线代替库
                Map.of("ST-A", BizPerms.of(Set.of(BizPerms.MANAGER)), "ST-B", BizPerms.of(Set.of(BizPerms.CLERK))));

        assertThat(ctx.staffRoles()).containsExactly(BizPerms.MANAGER);
        assertThat(ctx.can(BizPerms.ORDER_VIEW)).as("在 A 店是店长，能查订单").isTrue();

        BizContext atB = ctx.withStore("ST-B");
        assertThat(atB.staffRoles()).containsExactly(BizPerms.CLERK);
        assertThat(atB.can(BizPerms.ORDER_VIEW))
                .as("切到 B 店他只是店员 —— 角色跟着门店走，不跟着人走")
                .isFalse();
        assertThat(atB.can(BizPerms.ORDER_CREATE)).isTrue();

        // 没被授权的第三家店：零权限
        assertThat(ctx.withStore("ST-C").staffRoles()).isEmpty();
        assertThat(ctx.withStore("ST-C").can(BizPerms.VERIFY)).isFalse();
    }

    @Test
    @DisplayName("★ 老板不受门店授权限制 —— 他不在 mch_store_role 里")
    void ownerIgnoresStoreGrants() {
        BizContext owner = new BizContext("M1", Set.of(), Set.of(), Set.of("ST-A"),
                "ST-A", true);
        assertThat(owner.staffRoles()).containsExactly(BizPerms.OWNER);
        assertThat(owner.can(BizPerms.FINANCE)).isTrue();
        // 切到任何一家店都还是老板
        assertThat(owner.withStore("ST-X").can(BizPerms.FINANCE)).isTrue();
    }
    @Test void storedValueReceiptPermissionsAreExplicitAndNotImplicitManagerPowers() {
        for (var permission : List.of(BizPerms.SV_RECHARGE_CREATE, BizPerms.SV_RECHARGE_RECEIVE,
                BizPerms.SV_RECHARGE_READ)) {
            assertThat(BizPerms.can(Set.of(BizPerms.MANAGER), permission)).isFalse();
            assertThat(BizPerms.can(Set.of(BizPerms.OWNER), permission)).isTrue();
            assertThat(BizPerms.assignableCodes()).contains(permission);
        }
    }

    @Test
    @DisplayName("★ App 里还没有入口的码：角色页不下发，但仍可持有 —— 存量角色照常保存")
    void codesWithoutAppEntryAreHiddenButStillAssignable() {
        // TDD-B端角色页收起未接入App的权限码：收的是界面，不是后端校验
        for (String hidden : Set.of(
                BizPerms.PRICING_CONFIG_READ, BizPerms.PAY_ORDER_VIEW,
                BizPerms.ENT_USE, BizPerms.EXTERNAL_REFUND)) {
            assertThat(BizPerms.selectableCodes()).as(hidden + " 不该出现在角色页").doesNotContain(hidden);
            assertThat(BizPerms.assignableCodes()).as(hidden + " 仍可由自定义角色持有").contains(hidden);
        }
        // App 里有入口的照常下发
        assertThat(BizPerms.selectableCodes()).contains(BizPerms.SERVICE_TASK_SELF, BizPerms.DELIVERY_SELF, BizPerms.REVIEW);
        // 22 号 D8：店长导出报表在 App 有入口，自订角色可勾
        assertThat(BizPerms.selectableCodes()).contains(BizPerms.GOODS, BizPerms.FINANCE, BizPerms.PAY_COLLECT,
                BizPerms.INVOICE_ISSUE, BizPerms.SV_RECHARGE_RECEIVE, BizPerms.PRINT_EXTRA, BizPerms.REPORT_EXPORT);
        // 可见列表只会比可持有列表小，不会多出码来
        assertThat(BizPerms.assignableCodes()).containsAll(BizPerms.selectableCodes());
        assertThat(BizPerms.assignableCodes().size() - BizPerms.selectableCodes().size()).isEqualTo(20);
        assertThat(BizPerms.selectableCodes()).contains(BizPerms.PAY_OFFLINE_RECORD, BizPerms.ORDER_CREATE, BizPerms.ORDER_REPRICE,
                BizPerms.INVOICE_TAX_OVERRIDE, BizPerms.BOOKING_VIEW, BizPerms.BOOKING_MANAGE, BizPerms.CASH_RECEIVE);
        // 预置角色不受影响：店员照样能建单、看预约
        assertThat(BizPerms.can(Set.of(BizPerms.CLERK), BizPerms.ORDER_CREATE)).isTrue();
        assertThat(BizPerms.can(Set.of(BizPerms.CLERK), BizPerms.BOOKING_VIEW)).isFalse();
    }


    @Test
    @DisplayName("★★★ 手持 POS（15 号执行方案 §2.5）：店员收现金、刷卡收款、交自己的班，不改库存；店长收退款与全部 pos:*")
    void posRolesFollowUnifiedAuthPlan() {
        Set<String> clerk = Set.of(BizPerms.CLERK);
        assertThat(BizPerms.can(clerk, BizPerms.CASH_RECEIVE)).isTrue();
        assertThat(BizPerms.can(clerk, BizPerms.PAY_COLLECT)).isFalse();
        assertThat(BizPerms.can(clerk, BizPerms.POS_SHIFT_OWN)).isTrue();
        assertThat(BizPerms.can(clerk, BizPerms.STOCK)).as("D-4：收银员没有库存权限").isFalse();
        assertThat(BizPerms.can(clerk, BizPerms.PAY_REFUND)).isFalse();
        assertThat(BizPerms.can(clerk, BizPerms.POS_SHIFT_OTHERS)).isFalse();
        assertThat(BizPerms.can(Set.of(BizPerms.PICKER), BizPerms.STOCK)).isTrue();
        assertThat(BizPerms.can(Set.of(BizPerms.CLERK, BizPerms.PICKER), BizPerms.STOCK)).as("兼理货取并集").isTrue();

        Set<String> manager = Set.of(BizPerms.MANAGER);
        List<String> pos = List.of(BizPerms.POS_SHIFT_OWN, BizPerms.POS_SHIFT_OTHERS, BizPerms.POS_SHIFT_DAYEND,
                BizPerms.POS_CASH_DRAWER, BizPerms.POS_CASH_OUT, BizPerms.POS_REFUND_NORECEIPT, BizPerms.POS_DINE_VOID,
                BizPerms.POS_DINE_GIFT, BizPerms.POS_DINE_MERGE, BizPerms.POS_TERMINAL_ACTIVATE, BizPerms.POS_DEVICE,
                BizPerms.POS_DEVICE_UPDATE, BizPerms.POS_OFFLINE_LARGE);
        assertThat(pos).hasSize(13).allMatch(c -> c.startsWith("pos:"));
        for (String code : pos) {
            assertThat(BizPerms.can(manager, code)).as(code).isEqualTo(code.equals(BizPerms.POS_SHIFT_OTHERS));
            assertThat(BizPerms.LABELS).as("%s 要有一句话说明", code).containsKey(code);
            assertThat(BizPerms.selectableCodes()).as("%s 老板可在自定义角色里勾", code).contains(code);
        }
        for (String code : List.of(BizPerms.PAY_REFUND, BizPerms.PAY_STATEMENT, BizPerms.CASH_RECEIVE, BizPerms.PAY_COLLECT)) {
            assertThat(BizPerms.can(manager, code)).as(code).isEqualTo(code.equals(BizPerms.POS_SHIFT_OTHERS));
        }
        assertThat(BizPerms.can(manager, BizPerms.FINANCE)).as("结算仍只给老板").isFalse();
    }

    @Test
    void minimalRoleGrants() {
        assertThat(BizPerms.of(Set.of("CLERK"))).containsExactlyInAnyOrder(
                BizPerms.ORDER_CREATE, BizPerms.CASH_RECEIVE, BizPerms.POS_SHIFT_OWN);
        assertThat(BizPerms.of(Set.of("ORDER_TAKER"))).containsExactly(BizPerms.ORDER_CREATE);
        assertThat(BizPerms.of(Set.of("TECHNICIAN"))).containsExactly(BizPerms.SERVICE_TASK_SELF);
        assertThat(BizPerms.of(Set.of("MANAGER"))).containsExactlyInAnyOrder(
                BizPerms.ORDER_VIEW, BizPerms.POS_SHIFT_OTHERS, BizPerms.STOCK, BizPerms.STOCK_ALIGN,
                BizPerms.BOOKING_VIEW, BizPerms.BOOKING_MANAGE);
        assertThat(BizPerms.of(Set.of("COURIER"))).containsExactly("biz:delivery:self");
        assertThat(BizPerms.of(Set.of("CS"))).containsExactly(BizPerms.REVIEW);
        assertThat(BizPerms.of(Set.of("PICKER"))).containsExactlyInAnyOrder(BizPerms.STOCK, BizPerms.RECEIVE);
    }
}
