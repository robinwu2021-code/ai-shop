package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.user.StoreDirectoryPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 行业准入按门店的经营类型判；没填的、查不到的都回空（TDD-美业准入兼容与监控 AC2、AC3）。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class StoreBusinessTypeIT {
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StoreDirectoryPort stores;

    @Test
    void readsTheTypeAndTreatsBlankAsUnknown() {
        store("STBTSERVICE", "SERVICE");
        store("STBTBLANK", " ");
        store("STBTNULL", null);
        assertThat(stores.businessTypeOf("STBTSERVICE")).contains("SERVICE");
        assertThat(stores.businessTypeOf("STBTBLANK")).isEmpty();
        assertThat(stores.businessTypeOf("STBTNULL")).isEmpty();
        assertThat(stores.businessTypeOf("STBTMISSING")).isEmpty();
    }

    private void store(String storeNo, String type) {
        jdbc.update("INSERT INTO mch_store(tenant_no,store_no,entity_no,name,commerce_model,business_type_code,"
                + "created_at,updated_at) VALUES('MAIN',?,'EBT','store','STORE_V1',?,NOW(),NOW())", storeNo, type);
    }
}
