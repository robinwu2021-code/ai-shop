package ai.neargo.shop.numbering.store;

import static org.assertj.core.api.Assertions.*;
import ai.neargo.shop.numbering.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class DocumentNumberStoreTest {
    JdbcTemplate jdbc;
    DataSourceTransactionManager manager;
    JdbcDocumentNumberRepository repository;
    SegmentDocumentNumberGenerator generator;
    LocalDate date=LocalDate.of(2026,10,20);
    @BeforeEach void setup() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        manager=new DataSourceTransactionManager(ds); jdbc=new JdbcTemplate(ds);
        // 两种归属共用一对表（TDD-基础能力库对齐 1d）：发号游标 sys_sequence、单据号登记 core_document_number
        jdbc.execute("CREATE TABLE sys_sequence(seq_name VARCHAR(32) PRIMARY KEY,next_value BIGINT NOT NULL,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE core_document_number(document_no VARCHAR(32) PRIMARY KEY,tenant_no VARCHAR(64),document_type VARCHAR(40),source_system VARCHAR(32),source_resource_type VARCHAR(64),source_no VARCHAR(128),business_date DATE,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(tenant_no,document_type,source_system,source_resource_type,source_no))");
        repository=new JdbcDocumentNumberRepository(DocumentOwner.PAY,manager);
        generator=new SegmentDocumentNumberGenerator(repository,new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),3));
    }
    /** AC1：不配表名时登记在旧名 core_document_number，与改动前一致。 */
    @Test void registerTableDefaultsToTheLegacyName() {
        assertThat(repository.registerTable()).isEqualTo("core_document_number");
        assertThat(new JdbcDocumentNumberRepository(DocumentOwner.PAY,manager,null).registerTable()).isEqualTo("core_document_number");
        assertThat(new JdbcDocumentNumberRepository(DocumentOwner.PAY,manager," ").registerTable()).isEqualTo("core_document_number");
    }
    /** AC2：配成 n_base 的设计名 sys_document_number 时，登记、按来源查、按单号反查都走它，旧名表一行不写。 */
    @Test void designRegisterTableCarriesBindFindAndResolve() {
        jdbc.execute("CREATE TABLE sys_document_number(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),document_type VARCHAR(40),source_system VARCHAR(32),source_resource_type VARCHAR(32),source_no VARCHAR(128),document_no VARCHAR(32),business_date DATE,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(document_no),UNIQUE(tenant_no,document_type,source_system,source_resource_type,source_no))");
        var design=new JdbcDocumentNumberRepository(DocumentOwner.PAY,manager,"sys_document_number");
        var designGenerator=new SegmentDocumentNumberGenerator(design,new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),3));
        var source=new DocumentSource("MAIN","PAY","SV_RECHARGE","design-source");
        var first=designGenerator.reserve(DocumentType.SV_RECHARGE,date);
        new TransactionTemplate(manager).executeWithoutResult(tx->design.bind(DocumentType.SV_RECHARGE,source,first));
        // 同一来源重试拿回原号，不插第二行
        var retry=designGenerator.reserve(DocumentType.SV_RECHARGE,date);
        String rebound=new TransactionTemplate(manager).execute(tx->design.bind(DocumentType.SV_RECHARGE,source,retry));
        assertThat(rebound).isEqualTo(first.value());
        assertThat(design.findBySource(DocumentType.SV_RECHARGE,source)).contains(first.value());
        assertThat(design.resolve("MAIN",DocumentType.SV_RECHARGE,first.value())).contains(source);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_document_number",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_document_number",Integer.class)).isZero();
    }
    /** AC3：表名拼进 SQL，白名单外的值在构造时就拒绝（装配失败 = 拒绝启动）。 */
    @Test void unknownRegisterTableIsRejected() {
        assertThatThrownBy(()->new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager,"ord_main; DROP TABLE x"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("shop.numbering.register-table");
        assertThatThrownBy(()->new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager,"sys_sequence"))
            .isInstanceOf(IllegalStateException.class);
    }
    @Test void twoInstancesAndRestartNeverReuseNumbers() throws Exception {
        var second=new SegmentDocumentNumberGenerator(repository,new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),3));
        Set<String> numbers=ConcurrentHashMap.newKeySet();
        try(var pool=Executors.newFixedThreadPool(4)) {
            List<Future<?>> tasks=new ArrayList<>();
            for(int i=0;i<80;i++){var g=i%2==0?generator:second;tasks.add(pool.submit(()->assertThat(numbers.add(g.reserve(DocumentType.SV_RECHARGE,date).value())).isTrue()));}
            for(var task:tasks)task.get(10,TimeUnit.SECONDS);
        }
        assertThat(numbers).hasSize(80);
        var restarted=new SegmentDocumentNumberGenerator(repository,new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),3));
        assertThat(numbers).doesNotContain(restarted.reserve(DocumentType.SV_RECHARGE,date).value());
    }
    @Test void bindingRollsBackButReservedSequenceDoesNotAndReadDoesNotAllocate() {
        var source=new DocumentSource("MAIN","PAY","SV_RECHARGE","internal-long-source");
        assertThat(repository.findBySource(DocumentType.SV_RECHARGE,source)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_sequence",Integer.class)).isZero();
        var first=generator.reserve(DocumentType.SV_RECHARGE,date);
        new TransactionTemplate(manager).executeWithoutResult(tx->{repository.bind(DocumentType.SV_RECHARGE,source,first);tx.setRollbackOnly();});
        assertThat(repository.findBySource(DocumentType.SV_RECHARGE,source)).isEmpty();
        var next=generator.reserve(DocumentType.SV_RECHARGE,date);
        assertThat(next.value()).isNotEqualTo(first.value());
        new TransactionTemplate(manager).executeWithoutResult(tx->repository.bind(DocumentType.SV_RECHARGE,source,next));
        assertThat(repository.findBySource(DocumentType.SV_RECHARGE,source)).contains(next.value());
        assertThat(repository.resolve("OTHER",DocumentType.SV_RECHARGE,next.value())).isEmpty();
        assertThat(repository.resolve("MAIN",DocumentType.SV_RECHARGE,next.value())).contains(source);
    }
    @Test void transactionGuardAppliesEvenWhenCacheHasNumbersAndBindingRequiresOwnerTransaction() {
        generator.reserve(DocumentType.SV_RECHARGE,date);
        new TransactionTemplate(manager).executeWithoutResult(tx->
            assertThatThrownBy(()->generator.reserve(DocumentType.SV_RECHARGE,date)).isInstanceOf(IllegalStateException.class));
        assertThatThrownBy(()->generator.reserve(DocumentType.MARKETING_ACTIVITY,date)).isInstanceOf(IllegalArgumentException.class);
        var n=generator.reserve(DocumentType.SV_RECHARGE,date);
        assertThatThrownBy(()->repository.bind(DocumentType.SV_RECHARGE,new DocumentSource("T","PAY","R","S"),n)).isInstanceOf(IllegalStateException.class);
    }
    @Test void sameSourceConcurrentBindReturnsWinnerWithoutChangingItsDate() throws Exception {
        var source=new DocumentSource("MAIN","PAY","SV_RECHARGE","same-source");
        var one=generator.reserve(DocumentType.SV_RECHARGE,date);
        var two=generator.reserve(DocumentType.SV_RECHARGE,date.plusDays(1));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->new TransactionTemplate(manager).execute(tx->repository.bind(DocumentType.SV_RECHARGE,source,one)));
            var b=pool.submit(()->new TransactionTemplate(manager).execute(tx->repository.bind(DocumentType.SV_RECHARGE,source,two)));
            assertThat(a.get(10,TimeUnit.SECONDS)).isEqualTo(b.get(10,TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_document_number",Integer.class)).isEqualTo(1);
    }
    @Test void bothOwnersShareOneTablePairButOnlyAcceptTheirOwnTypes() {
        var coreRepository=new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager);
        var core=new SegmentDocumentNumberGenerator(coreRepository,new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),2));
        assertThat(core.reserve(DocumentType.MARKETING_ACTIVITY,date).value()).isEqualTo("PT20261020000001");
        assertThat(generator.reserve(DocumentType.SV_RECHARGE,date).value()).isEqualTo("PR20261020000001");
        assertThat(jdbc.queryForList("SELECT seq_name FROM sys_sequence ORDER BY seq_name",String.class))
            .containsExactly("doc:PR:20261020","doc:PT:20261020");
        var coreSource=new DocumentSource("MAIN","CORE","ACTIVITY","A1");
        var paySource=new DocumentSource("MAIN","PAY","SV_RECHARGE","R1");
        var coreNo=core.reserve(DocumentType.MARKETING_ACTIVITY,date);
        var payNo=generator.reserve(DocumentType.SV_RECHARGE,date);
        new TransactionTemplate(manager).executeWithoutResult(tx->{
            coreRepository.bind(DocumentType.MARKETING_ACTIVITY,coreSource,coreNo);
            repository.bind(DocumentType.SV_RECHARGE,paySource,payNo);
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_document_number",Integer.class)).isEqualTo(2);
        assertThat(repository.resolve("MAIN",DocumentType.SV_RECHARGE,payNo.value())).contains(paySource);
        assertThatThrownBy(()->core.reserve(DocumentType.SV_RECHARGE,date)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->repository.findBySource(DocumentType.MARKETING_ACTIVITY,coreSource)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void namedSegmentsUseTheSameSequenceTableAndAreNeverReturnedOnRollback() {
        var core=new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager);
        assertThat(core.claimSegment("ord_main",10)).containsExactly(1L,10L);
        // 订单号在下单事务里领段：段在独立事务里提交，外层回滚也不退回游标
        new TransactionTemplate(manager).executeWithoutResult(tx->{
            assertThat(core.claimSegment("ord_main",10)).containsExactly(11L,20L);
            tx.setRollbackOnly();
        });
        assertThat(core.claimSegment("ord_main",10)).containsExactly(21L,30L);
        assertThat(jdbc.queryForObject("SELECT next_value FROM sys_sequence WHERE seq_name='ord_main'",Long.class)).isEqualTo(30L);
    }
    @Test void singlePhysicalConnectionRejectsNestedReservationBeforeAcquiringAnotherConnection() {
        var ds=new org.springframework.jdbc.datasource.SingleConnectionDataSource(
            "jdbc:h2:mem:single-"+UUID.randomUUID()+";MODE=MySQL","sa","",true);
        var tm=new DataSourceTransactionManager(ds);
        var single=new SegmentDocumentNumberGenerator(new JdbcDocumentNumberRepository(DocumentOwner.PAY,tm),
            new DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),1));
        try {
            new TransactionTemplate(tm).executeWithoutResult(tx->
                assertThatThrownBy(()->single.reserve(DocumentType.SV_RECHARGE,date)).isInstanceOf(IllegalStateException.class));
        } finally { ds.destroy(); }
    }
    @Test void businessZoneBatchLimitsAndSequenceOverflowAreExplicit() {
        assertThat(generator.reserve(DocumentType.SV_RECHARGE,Instant.parse("2026-10-19T16:00:00Z")).businessDate()).isEqualTo(date);
        assertThat(generator.reserve(DocumentType.SV_RECHARGE,date,5)).hasSize(5);
        assertThatThrownBy(()->generator.reserve(DocumentType.SV_RECHARGE,date,10001)).isInstanceOf(IllegalArgumentException.class);
        jdbc.update("INSERT INTO sys_sequence(seq_name,next_value) VALUES(?,?)","doc:SV:20261020",Long.MAX_VALUE-1);
        assertThatThrownBy(()->generator.reserve(DocumentType.SV_VOUCHER,date)).isInstanceOf(IllegalStateException.class);
    }

    /** 22 号 D1：新格式前缀按前缀全局计数（不分日期行），满 999999 回到 000001；当天出号量另有统计 */
    @Test void sequencedPrefixesCountGloballyWrapAndKeepADailyCount() {
        var core=new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager);
        var seq=new PrefixSequences(core,Clock.fixed(Instant.parse("2026-12-14T02:00:00Z"),ZoneId.of("Asia/Taipei")));
        assertThat(seq.next("TPA")).isEqualTo("TPA261214000001");
        assertThat(seq.next("TPA")).isEqualTo("TPA261214000002");
        // 一个前缀一行计数器，不含日期；步长取注册表（TPA 20）
        assertThat(jdbc.queryForObject("SELECT next_value FROM sys_sequence WHERE seq_name='doc:TPA'",Long.class)).isEqualTo(20L);
        assertThat(jdbc.queryForObject("SELECT next_value FROM sys_sequence WHERE seq_name='cnt:TPA:261214'",Long.class)).isEqualTo(20L);
        // 次日接着数，不归零
        var tomorrow=new PrefixSequences(core,Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"),ZoneId.of("Asia/Taipei")));
        assertThat(tomorrow.next("TPA")).isEqualTo("TPA261215000021");
        // 回绕：计数器到 999999 之后回到 000001；撞上已占用的号就取下一个，最多 3 次
        jdbc.update("UPDATE sys_sequence SET next_value=? WHERE seq_name='doc:TPA'",999_998L);
        var wrap=new PrefixSequences(core,Clock.fixed(Instant.parse("2026-12-14T02:00:00Z"),ZoneId.of("Asia/Taipei")));
        assertThat(wrap.next("TPA")).isEqualTo("TPA261214999999");
        assertThat(wrap.next("TPA",no->no.equals("TPA261214000001"))).isEqualTo("TPA261214000002");
        assertThatThrownBy(()->wrap.next("TPA",no->true)).isInstanceOf(IllegalStateException.class);
        // 没登记 / 不按新格式的前缀不发
        assertThatThrownBy(()->seq.next("ZZZ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->seq.next("PR")).isInstanceOf(IllegalArgumentException.class);
    }

    /** 单据号服务里 format=SEQ6 的类型（OD、OS）走新格式，与统一号码工具同一个计数器；其余类型仍是旧格式 */
    @Test void sequencedDocumentTypesUseTheNewFormatAndLegacyTypesDoNot() {
        var core=new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager);
        var g=new SegmentDocumentNumberGenerator(core,new DocumentNumberProperties(ZoneId.of("Asia/Taipei"),3));
        assertThat(g.reserve(DocumentType.TRADE_ORDER,LocalDate.of(2026,12,14)).value()).isEqualTo("OD261214000001");
        assertThat(g.reserve(DocumentType.TRADE_ORDER,LocalDate.of(2026,12,15)).value()).isEqualTo("OD261215000002");
        assertThat(g.reserve(DocumentType.MARKETING_ACTIVITY,date).value()).isEqualTo("PT20261020000001");
    }

    /** Pocket 离线号段：只给 offline=Y 的前缀，与在线出号同一个计数器，不跨回绕点 */
    @Test void offlineSegmentsShareTheCounterAndNeverCrossTheWrap() {
        var core=new JdbcDocumentNumberRepository(DocumentOwner.CORE,manager);
        var seq=new PrefixSequences(core,Clock.fixed(Instant.parse("2026-12-14T02:00:00Z"),ZoneId.of("Asia/Taipei")));
        assertThat(seq.allocate("SH",30)).isEqualTo(new SequenceNumbers.Range("SH",1,30));
        assertThat(seq.next("SH")).isEqualTo("SH261214000031");
        jdbc.update("INSERT INTO sys_sequence(seq_name,next_value) VALUES('doc:L',?)",999_990L);
        assertThat(seq.allocate("L",30)).isEqualTo(new SequenceNumbers.Range("L",999_991,999_999));
        assertThat(seq.allocate("L",5)).isEqualTo(new SequenceNumbers.Range("L",22,26));
        assertThatThrownBy(()->seq.allocate("OD",5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->seq.allocate("SH",0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->seq.allocate("SH",1001)).isInstanceOf(IllegalArgumentException.class);
    }
}
