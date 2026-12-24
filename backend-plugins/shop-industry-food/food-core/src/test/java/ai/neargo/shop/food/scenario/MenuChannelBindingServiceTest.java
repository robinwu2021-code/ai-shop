package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CreateMenuChannelBindingReq;
import org.mybatis.spring.SqlSessionTemplate;
import java.util.List;
import ai.neargo.shop.food.dto.UpdateMenuChannelBindingReq;
import ai.neargo.shop.food.mapper.FoodMappers.MenuChannelBindingMapper;
import ai.neargo.shop.food.service.impl.MenuChannelBindingServiceImpl;
import ai.neargo.shop.food.spi.MenuChannelAuthorityPort;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Real binding and owner rows verify local draft invalidation and external activation authority. */
class MenuChannelBindingServiceTest extends FoodWriteGuardFixture {
    record State(Fixture fixture,MenuChannelBindingServiceImpl service,
            AtomicBoolean authorized,AtomicBoolean fail,AtomicBoolean outage) { }
    private void run(Consumer<State> test) {
        runner()
                // 按「无订阅者」语义验证（866e3870f）：这里登记自己的仅归档路由，不用共享夹具的测试订阅者
                .withPropertyValues("test.policy.subscriber=false")
                .withUserConfiguration(StorePolicyPublicationTest.Publication.class).run(c -> {
            var f=prepare(c); StorePolicyPublicationTest.createPolicyTables(f);
            String common="id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    +"entity_no VARCHAR(32),created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),"
                    +"updated_by VARCHAR(32),version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
            ProductTables.create(f.sql());
            f.sql().execute("CREATE TABLE fnb_menu_channel_binding ("+common+"binding_no VARCHAR(32) UNIQUE,"
                    +"menu_no VARCHAR(32),store_no VARCHAR(32),provider VARCHAR(32),channel_account_ref VARCHAR(64),"
                    +"external_store_ref VARCHAR(64),status VARCHAR(16))");
            ProductTables.menu(f.sql(),"E","A","MENU","PUBLISHED");
            var template=c.getBean(SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(MenuChannelBindingMapper.class))
                template.getConfiguration().addMapper(MenuChannelBindingMapper.class);
            var allow=new AtomicBoolean(); var fail=new AtomicBoolean(); var outage=new AtomicBoolean();
            MenuChannelAuthorityPort authority=new MenuChannelAuthorityPort() {
                @Override public boolean authorized(String e,String s,String p,String a,String x) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    if(outage.get()) throw new IllegalStateException("channel unavailable");
                    return allow.get() && "E".equals(e) && "A".equals(s) && "DELIVEROO".equals(p)
                            && "ACCOUNT".equals(a) && "EXTERNAL".equals(x);
                }
                @Override public boolean pricePolicyAuthorized(String e,String s,String b,String p) { return false; }
            };
            var service=new MenuChannelBindingServiceImpl(template.getMapper(MenuChannelBindingMapper.class),
                    ProductTables.menus(template,c.getBean(ObjectMapper.class)),
                    new ConfigReceipts(FoodAuditFault.failAfterInsert(c.getBean(OperationReceiptMapper.class),
                            fail::get,"after-binding-audit"),c.getBean(PlatformTransactionManager.class)),
                    c.getBean(RequestIdempotencyPort.class),c.getBean(ObjectMapper.class),c.getBean(PlatformTransactionManager.class),() -> authority);
            test.accept(new State(f,service,allow,fail,outage));
        });
    }
    @Test void createsUnverifiedDraftAndActivationNeedsRealAuthorityOutsideTransaction() {
        run(t -> {
            var f=t.fixture();
            var s=t.service(); var req=new CreateMenuChannelBindingReq("MENU","DELIVEROO","ACCOUNT","EXTERNAL");
            var draft=s.createBinding("E","A","actor",req,"create");
            assertThat(draft.status()).isEqualTo("DRAFT");
            assertThat(s.createBinding("E","A","actor",req,"create")).isEqualTo(draft);
            code(() -> s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"ACTIVE","EXTERNAL"),"deny"),ErrorCode.CONFLICT);
            assertThat(s.getBinding("E","A",draft.bindingNo()).version()).isZero();
            t.authorized().set(true);
            var active=s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"ACTIVE","EXTERNAL"),"activate");
            assertThat(active.version()).isEqualTo(1); assertThat(active.status()).isEqualTo("ACTIVE");
            assertThat(f.sql().queryForObject("SELECT version FROM prd_store_catalog",Long.class)).isEqualTo(2);
            t.outage().set(true);
            assertThat(s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"ACTIVE","EXTERNAL"),"activate")).isEqualTo(active);
            code(() -> s.getBinding("E","B",draft.bindingNo()),ErrorCode.NOT_FOUND);
            assertThat(s.listBindings("E","A",1,20,"DELIVEROO","MENU").total()).isEqualTo(1);
            assertThat(s.listBindings("E","B",1,20,null,null).total()).isZero();
        });
    }
    @Test void disabledOwnerStaleCasAndImmutableBindingIdentityCannotBeBypassed() {
        run(t -> {
            var f=t.fixture();
            var s=t.service();
            var draft=s.createBinding("E","A","actor",
                    new CreateMenuChannelBindingReq("MENU","KEETA","PLANNED","PLANNED"),"draft");
            code(() -> s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"ACTIVE","PLANNED"),"keeta"),ErrorCode.CONFLICT);
            s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"DISABLED","PLANNED"),"disable");
            code(() -> s.updateBinding("E","A",draft.bindingNo(),"actor",
                    new UpdateMenuChannelBindingReq(0L,"DISABLED","PLANNED"),"stale"),ErrorCode.CONFLICT);
            f.sql().update("UPDATE prd_store_catalog SET status='DISABLED' WHERE catalog_no=?","MENU");
            code(() -> s.createBinding("E","A","actor",
                    new CreateMenuChannelBindingReq("MENU","DELIVEROO","A","X"),"owner-disabled"),
                    ErrorCode.CONFLICT);
            code(() -> s.createBinding("E","A","other",
                    new CreateMenuChannelBindingReq("MENU","KEETA","PLANNED","PLANNED"),"draft"),
                    ErrorCode.NOT_FOUND);
        });
    }
    static void code(Runnable action,ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
