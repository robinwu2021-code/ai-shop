package ai.neargo.shop.food.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.dto.TableCommands;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 新格式请求体：编号与原请求体平铺在同一层（TDD-餐饮点餐主链 §2 M1）。 */
class TableCommandsJsonTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void identifierAndOriginalBodyShareOneLevel() {
        var update = json.readValue(
                "{\"tableNo\":\"T1\",\"areaNo\":\"A1\",\"name\":\"窗边\",\"capacity\":4,\"sortNo\":1,\"version\":3}",
                TableCommands.TableUpdate.class);
        assertThat(update.tableNo()).isEqualTo("T1");
        assertThat(update.table().areaNo()).isEqualTo("A1");
        assertThat(update.table().version()).isEqualTo(3L);
    }

    @Test
    void storeMayBeOmittedAndFiltersStayOptional() {
        var list = json.readValue("{\"status\":\"ACTIVE\"}", TableCommands.TableList.class);
        assertThat(list.storeNo()).isNull();
        assertThat(list.query().status()).isEqualTo("ACTIVE");
        assertThat(json.readValue("{}", TableCommands.TableList.class).storeNo()).isNull();
    }

    @Test
    void unknownFieldsAreStillRejected() {
        assertThatThrownBy(() -> json.readValue(
                "{\"tableNo\":\"T1\",\"version\":3,\"reason\":\"坏了\",\"owner\":\"x\"}",
                TableCommands.TableArchive.class)).isInstanceOf(RuntimeException.class);
    }
}
