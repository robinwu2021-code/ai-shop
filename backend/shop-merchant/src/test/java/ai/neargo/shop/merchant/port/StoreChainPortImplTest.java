package ai.neargo.shop.merchant.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.org.StoreChainPort;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@DisplayName("门店所属连锁：直营 / 加盟看门店主体的集团，要不要清分看门店主体是不是连锁主体")
class StoreChainPortImplTest {

    private JdbcTemplate db;
    private StoreChainPort port;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:store-chain-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        db.execute("CREATE TABLE mch_store(tenant_no varchar(32),entity_no varchar(64),store_no varchar(64),"
                + "status varchar(24),deleted int)");
        db.execute("CREATE TABLE mch_entity(tenant_no varchar(32),entity_no varchar(64),management_no varchar(64),deleted int)");
        db.execute("CREATE TABLE mch_chain(tenant_no varchar(32),chain_no varchar(64),brand_no varchar(64),"
                + "management_no varchar(64),entity_no varchar(64),status varchar(24),scope_revision bigint,deleted int)");
        db.execute("CREATE TABLE mch_chain_store(tenant_no varchar(32),binding_no varchar(64),"
                + "chain_no varchar(64),store_no varchar(64),status varchar(24),deleted int)");
        // HQ、SUB 同属集团 G1；F1 属 G2；N1 还没回填集团
        db.update("INSERT INTO mch_entity VALUES('MAIN','HQ','G1',0),('MAIN','SUB','G1',0),('MAIN','F1','G2',0),('MAIN','N1',NULL,0)");
        db.update("INSERT INTO mch_store VALUES('MAIN','HQ','S1','ACTIVE',0),('MAIN','F1','S2','ACTIVE',0),"
                + "('MAIN','HQ','S3','ACTIVE',0),('MAIN','HQ','S4','ACTIVE',0),('MAIN','SUB','S5','ACTIVE',0),"
                + "('MAIN','N1','S6','ACTIVE',0)");
        db.update("INSERT INTO mch_chain VALUES('MAIN','C1','B1','G1','HQ','ACTIVE',7,0),"
                + "('MAIN','C2','B1','G1','HQ','INACTIVE',1,0),('MAIN','C3','B2','G2','N1','ACTIVE',2,0)");
        db.update("INSERT INTO mch_chain_store VALUES('MAIN','BS1','C1','S1','ACTIVE',0),"
                + "('MAIN','BS2','C1','S2','ACTIVE',0),('MAIN','BS3','C1','S3','ENDED',0),"
                + "('MAIN','BS4','C2','S4','ACTIVE',0),('MAIN','BS5','C1','S5','ACTIVE',0),('MAIN','BS6','C3','S6','ACTIVE',0)");
        port = new StoreChainPortImpl(db);
    }

    @Test
    void storeOfTheChainEntityIsDirectWithoutClearing() {
        var chain = port.chainOf("MAIN", "S1").orElseThrow();
        assertThat(chain.chainNo()).isEqualTo("C1");
        assertThat(chain.brandNo()).isEqualTo("B1");
        assertThat(chain.managementNo()).isEqualTo("G1");
        assertThat(chain.chainEntityNo()).isEqualTo("HQ");
        assertThat(chain.storeEntityNo()).isEqualTo("HQ");
        assertThat(chain.revision()).isEqualTo(7);
        assertThat(chain.ownership()).isEqualTo(StoreChainPort.Ownership.DIRECT);
        assertThat(chain.clearingRequired()).isFalse();
    }

    @Test
    void anotherEntityOfTheSameGroupIsDirectButNeedsClearing() {
        var chain = port.chainOf("MAIN", "S5").orElseThrow();
        assertThat(chain.direct()).isTrue();
        assertThat(chain.clearingRequired()).isTrue();
    }

    @Test
    void storeOfAnotherGroupIsFranchisedAndNeedsClearing() {
        var chain = port.chainOf("MAIN", "S2").orElseThrow();
        assertThat(chain.storeEntityNo()).isEqualTo("F1");
        assertThat(chain.storeManagementNo()).isEqualTo("G2");
        assertThat(chain.franchised()).isTrue();
        assertThat(chain.direct()).isFalse();
        assertThat(chain.clearingRequired()).isTrue();
    }

    @Test
    void chainEntityNotYetInAGroupStillCountsAsDirect() {
        var chain = port.chainOf("MAIN", "S6").orElseThrow();
        assertThat(chain.storeManagementNo()).isNull();
        assertThat(chain.direct()).isTrue();
        assertThat(chain.clearingRequired()).isFalse();
    }

    @Test
    void endedBindingOrInactiveChainIsNoChain() {
        assertThat(port.chainOf("MAIN", "S3")).as("成员已结束").isEmpty();
        assertThat(port.chainOf("MAIN", "S4")).as("连锁已停用").isEmpty();
        assertThat(port.chainOf("MAIN", "S9")).as("没有这家店").isEmpty();
    }
}
