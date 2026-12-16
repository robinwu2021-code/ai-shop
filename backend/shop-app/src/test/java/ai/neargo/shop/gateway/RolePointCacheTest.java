package ai.neargo.shop.gateway;

import ai.neargo.shop.merchant.entity.MchRole;
import ai.neargo.shop.merchant.service.impl.RolePointStore;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RolePointCacheTest {
    @Test
    void repeatedReadHitsCacheAndVersionChangeEvicts() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:points;DB_CLOSE_DELAY=-1"));
        db.execute("create table mch_role_point(id int, tenant_no varchar, entity_no varchar, role_code varchar, perm_code varchar)");
        db.update("insert into mch_role_point values(1,'MAIN','E','R','cash'),(2,'MAIN','F','R','stock')");
        var points = spy(new RolePointStore(db));
        var role = new MchRole();
        role.setEntityNo("E");
        role.setRoleCode("R");
        role.setTenantNo("MAIN");
        role.setId(1L);
        role.setVersion(1L);
        var key = new RolePointStore.Key("E", "R");
        assertThat(points.effectivePoints(List.of(role)).get(key)).containsExactly("cash");
        assertThat(points.effectivePoints(List.of(role)).get(key)).containsExactly("cash");
        verify(points, times(1)).of(anyCollection());
        db.update("delete from mch_role_point where entity_no='E'");
        role.setVersion(2L);
        assertThat(points.effectivePoints(List.of(role)).get(key)).isEmpty();
        verify(points, times(2)).of(anyCollection());
        role.setEntityNo("F");
        assertThat(points.effectivePoints(List.of(role)).get(new RolePointStore.Key("F", "R"))).containsExactly("stock");
    }
}
