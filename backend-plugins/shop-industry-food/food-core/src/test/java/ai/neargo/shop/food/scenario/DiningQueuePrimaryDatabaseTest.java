package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.QueueContracts.SeatQueueReq;
import ai.neargo.shop.food.entity.FnbQueueTicket;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.QueueTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.QueueServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 排队入座在真实 MySQL 上：排号先标入座中、开台各自提交（先占桌、后建帐单、失败补偿）、最后标已入座。 */
@EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
class DiningQueuePrimaryDatabaseTest extends FoodWriteGuardFixture {
    /** 开台被明确拒绝（桌被占）：开台的补偿放回桌台，排号退回已叫号，用当前版本换桌再入座。 */
    @Test void tableConflictReturnsTicketToCalledAndCanRetryAnotherTable() {
        run((c,f,checks,queue,helper,fail) -> {
            var occupied=helper.table(c,"TAKEN"); var available=helper.table(c,"FREE");
            checks.openCheck("E","A","actor",helper.open(occupied,2,"EXCLUSIVE"),"other-party");
            var stale=helper.open(occupied,2,"EXCLUSIVE");
            assertThatThrownBy(() -> queue.seat("E","A","actor","Q",new SeatQueueReq(0L,stale)))
                    .isInstanceOf(BizException.class);
            var called=queue.get("E","A","actor","Q");
            assertThat(called.status()).isEqualTo("CALLED");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent WHERE idem_key='QUEUE_SEAT:Q'",Integer.class)).isZero();
            var result=queue.seat("E","A","actor","Q",new SeatQueueReq(called.version(),helper.open(available,2,"EXCLUSIVE")));
            assertThat(result.status()).isEqualTo("SEATED");
            assertThat(checks.getCheck("E","A",result.checkNo()).check().tableNos()).containsExactly(available.tableNo());
        });
    }
    /** 开台已提交、标已入座失败：排号保持入座中，帐单与占台留着；同一请求重试挂上同一张帐单，不再开第二张。 */
    @Test void seatedMarkFailureKeepsSeatingAndRetryLinksTheSameCheck() {
        run((c,f,checks,queue,helper,fail) -> {
            var table=helper.table(c,"T1");
            fail.set(true);
            var request=new SeatQueueReq(0L,helper.open(table,2,"EXCLUSIVE"));
            assertThatThrownBy(() -> queue.seat("E","A","actor","Q",request))
                    .isInstanceOf(IllegalStateException.class).hasMessage("seated-mark-failed");
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_queue_ticket WHERE ticket_no='Q'",String.class)).isEqualTo("SEATING");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isOne();
            fail.set(false);
            var seated=queue.seat("E","A","actor","Q",request);
            assertThat(seated.status()).isEqualTo("SEATED");
            assertThat(queue.seat("E","A","actor","Q",request).checkNo()).isEqualTo(seated.checkNo());
            assertThat(f.sql().queryForObject("SELECT check_no FROM fnb_check",String.class)).isEqualTo(seated.checkNo());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='OPEN_CHECK'",Integer.class)).isOne();
        });
    }
    /** 防重记录与排队同一个事务：记录写不进去时排号也不变，重试后两样都在。 */
    @Test void receiptFailureLeavesTheTicketUnseatedAndRetryWritesBoth() {
        run((c,f,checks,queue,helper,fail) -> {
            var request=new SeatQueueReq(0L,helper.open(helper.table(c,"T1"),2,"EXCLUSIVE"));
            receiptDown.set(true);
            assertThatThrownBy(() -> queue.seat("E","A","actor","Q",request)).hasMessage("receipt-failed");
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_queue_ticket WHERE ticket_no='Q'",String.class)).isEqualTo("SEATING");
            assertThat(seatedReceipts(f)).isZero();
            receiptDown.set(false);
            assertThat(queue.seat("E","A","actor","Q",request).status()).isEqualTo("SEATED");
            assertThat(seatedReceipts(f)).isOne();
        });
    }
    private static int seatedReceipts(Fixture f) {
        return f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='QUEUE_SEATED'",Integer.class);
    }
    private final AtomicBoolean receiptDown=new AtomicBoolean();
    private OperationReceiptMapper receipts(OperationReceiptMapper rows) {
        return (OperationReceiptMapper)java.lang.reflect.Proxy.newProxyInstance(
                OperationReceiptMapper.class.getClassLoader(),new Class<?>[]{OperationReceiptMapper.class},(proxy,method,args) -> {
            if(receiptDown.get() && "insert".equals(method.getName())) throw new IllegalStateException("receipt-failed");
            try { return method.invoke(rows,args); }
            catch(java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
        });
    }
    /** 开台不加入调用方事务（先占桌、后建帐单各自提交）；排队入座在排队事务之外开台。 */
    @Test void checkCommandsRefuseToJoinACallerTransaction() {
        run((c,f,checks,queue,helper,fail) -> {
            var table=helper.table(c,"T1"); var request=helper.open(table,2,"EXCLUSIVE");
            assertThatThrownBy(() -> f.tx().execute(status -> checks.openCheck("E","A","actor",request,"joined")))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isZero();
            assertThat(queue.seat("E","A","actor","Q",new SeatQueueReq(0L,request)).status()).isEqualTo("SEATED");
        });
    }
    private void run(Case test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                DiningSessionTest.Sessions.class,CheckServiceTest.Checks.class,QueueMapper.class).run(c -> {
            var helper=new CheckServiceTest(); var f=helper.fixture(c);
            new ResourceDatabasePopulator(new ClassPathResource("db/industry/food/V10__queue_ticket.sql"),
                    new ClassPathResource("db/industry/food/V44__queue_short_no.sql")).execute(f.source());
            f.sql().update("INSERT INTO fnb_queue_ticket(entity_no,created_at,created_by,updated_at,updated_by,ticket_no,"
                    +"store_no,business_date,party_size,status,request_key,request_hash) "
                    +"VALUES('E',NOW(),'actor',NOW(),'actor','Q','A','2026-10-24',2,'CALLED',?,?)","1".repeat(64),"2".repeat(64));
            var fail=new AtomicBoolean(); var rows=c.getBean(QueueTicketMapper.class);
            // 标已入座（排号最后一次更新）时失败：开台已各自提交。
            QueueTicketMapper tickets=(QueueTicketMapper)java.lang.reflect.Proxy.newProxyInstance(
                    QueueTicketMapper.class.getClassLoader(),new Class<?>[]{QueueTicketMapper.class},(proxy,method,args) -> {
                if(fail.get() && "updateById".equals(method.getName()) && args!=null && args.length==1
                        && args[0] instanceof FnbQueueTicket row && "SEATED".equals(row.getStatus()))
                    throw new IllegalStateException("seated-mark-failed");
                try { return method.invoke(rows,args); }
                catch(java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
            });
            StoreCardQueryPort stores=numbers -> Map.of("A",new StoreCard("A","Store","E",null,"ACTIVE",true,null,null,null,null,0,0));
            var checks=c.getBean(CheckService.class);
            var queue=new QueueServiceImpl(tickets,c.getBean(StorePolicyMapper.class),
                    receipts(c.getBean(OperationReceiptMapper.class)),c.getBean(StoreOperationService.class),checks,stores,
                    c.getBean(RequestIdempotencyPort.class),c.getBean(ObjectMapper.class),c.getBean(PlatformTransactionManager.class));
            test.run(c,f,checks,queue,helper,fail);
        });
    }
    private interface Case {
        void run(org.springframework.boot.test.context.assertj.AssertableApplicationContext context,Fixture fixture,
                CheckService checks,QueueServiceImpl queue,CheckServiceTest helper,AtomicBoolean fail);
    }
    @Configuration(proxyBeanMethods=false) static class QueueMapper {
        @Bean MapperFactoryBean<QueueTicketMapper> queueTicketMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            var mapper=new MapperFactoryBean<>(QueueTicketMapper.class);mapper.setSqlSessionTemplate(template);return mapper;
        }
    }
}
