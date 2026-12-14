package ai.neargo.shop.merchant.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizDetailedException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** U8 的纯规则部分（19 号方案 §3.3）：下一个编号与手动编号校验。并发与落库见 StoreEmployeeLoginFlowTest。 */
class EmployeeCodesTest {

    @Test
    @DisplayName("下一个编号：至少 1002；取纯数字最大值 + 1，非数字的旧编号不参与；超过 8 位时取 1002 起的空号")
    void nextFree() {
        assertThat(EmployeeCodes.nextFree(List.of())).isEqualTo("1002");
        assertThat(EmployeeCodes.nextFree(List.of("1001"))).isEqualTo("1002");
        assertThat(EmployeeCodes.nextFree(Arrays.asList("1001", "0007", "A12", null, "1005"))).isEqualTo("1006");
        assertThat(EmployeeCodes.nextFree(List.of("1001", "99999999", "1002"))).isEqualTo("1003");
    }

    @Test
    @DisplayName("手动编号：4–8 位数字；1001 留给老板")
    void requireAssignable() {
        EmployeeCodes.requireAssignable("1002");
        EmployeeCodes.requireAssignable("12345678");
        assertThatThrownBy(() -> EmployeeCodes.requireAssignable("123")).hasFieldOrPropertyWithValue("errorCode",
                ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> EmployeeCodes.requireAssignable("1001"))
                .isInstanceOfSatisfying(BizDetailedException.class,
                        e -> assertThat(e.details()).containsEntry("reason", "EMPLOYEE_CODE_RESERVED"));
    }
}
