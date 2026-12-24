package ai.neargo.shop.promotion.cost;

import ai.neargo.shop.promotion.cost.impl.BrandPromotionCostServiceImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.ActivityFact;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.GenerateStatement;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.RevisionCommand;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.SaveRule;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import ai.neargo.shop.promotion.service.impl.MarketingCurrency;
import ai.neargo.shop.spi.marketing.BrandPromotionScopePort;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.service.CanonicalRefundExecutionJournal;
import ai.neargo.shop.trade.port.RefundQuantityFactsPortImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Explicitly opt in with an isolated local MySQL9 database; no payment owner or in-memory financial surrogate. */
@EnabledIfSystemProperty(named="promotion.cost.mysql.url",matches="jdbc:mysql://127\\.0\\.0\\.1:3308/cm_cost_[a-z0-9_]+\\?.*")
class BrandPromotionCostNativeMysqlTest {
    @Test void frozenVersionPaidTruthCumulativeRefundsAndPermanentCommandsStayConserved() throws Exception {
        var f=new Fixture();
        // A current cross-entity member has a legitimate empty financial history before first publication.
        assertThat(f.cost.list(f.actor,"E2")).isEmpty();
        assertThatThrownBy(()->f.cost.list(f.actor,"FOREIGN")).isInstanceOf(BizException.class);
        var draft=f.run(()->f.cost.saveRule(f.actor,new SaveRule("first",3300,6700),"rule-save"));
        assertThatThrownBy(()->f.cost.validate(f.actor,draft.ruleVersionNo(),List.of("S2")))
                .isInstanceOf(BizException.class);
        var rule=f.run(()->f.cost.publishRule(f.actor,draft.ruleVersionNo(),0,"rule-publish"));
        f.run(()->{f.cost.freeze(f.actor,rule.ruleVersionNo(),"ACTIVITY","A1","AV1",List.of("S2"));return null;});
        f.run(()->{f.cost.freeze(f.actor,rule.ruleVersionNo(),"ACTIVITY","A1","AV1",List.of("S2"));return null;});
        f.db.update("INSERT INTO ord_pay_group VALUES('MAIN','O1','TWD',NULL)");
        f.db.update("INSERT INTO ord_item VALUES(1,'MAIN','SUB1',3,900,0)");
        f.run(()->{f.cost.captureActivity(new ActivityFact("MAIN","AP1","A1","AV1","O1","SUB1","E2","S2",101));return null;});
        var period=new GenerateStatement(null,Instant.now().plusSeconds(600));
        assertThatThrownBy(()->f.run(()->f.cost.generate(f.actor,"HQ",period,"unpaid")))
                .isInstanceOf(BizException.class);
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM pmt_brand_cost_fact",Long.class)).isZero();
        f.db.update("UPDATE ord_pay_group SET paid_at=?",Instant.now().toEpochMilli());
        var hq=f.run(()->f.cost.generate(f.actor,"HQ",period,"hq-generate"));
        var store=f.run(()->f.cost.generate(f.actor,"E2",period,"store-generate"));
        assertThat(hq.totalMinor()).isEqualTo(33);
        assertThat(store.totalMinor()).isEqualTo(68);
        var confirmed=f.run(()->f.cost.confirm(f.actor,"HQ",hq.statementNo(),new RevisionCommand(0),"hq-confirm"));
        f.run(()->f.cost.confirm(f.actor,"E2",store.statementNo(),new RevisionCommand(0),"store-confirm"));
        assertThat(f.run(()->f.cost.confirm(f.actor,"HQ",hq.statementNo(),new RevisionCommand(0),"hq-confirm")))
                .isEqualTo(confirmed);
        assertThat(f.run(()->f.cost.generate(f.actor,"HQ",period,"hq-generate"))).isEqualTo(hq);
        assertThatThrownBy(()->f.cost.get(f.actor,"E2",hq.statementNo())).isInstanceOf(BizException.class);

        var next=f.run(()->f.cost.saveRule(f.actor,new SaveRule("new",10000,0),"rule-next"));
        f.run(()->f.cost.publishRule(f.actor,next.ruleVersionNo(),0,"next-publish"));
        f.refund("R1",1,Instant.now().toEpochMilli());
        var adjustment=f.run(()->f.cost.generate(f.actor,"HQ",period,"refund-1"));
        assertThat(adjustment.totalMinor()).isEqualTo(-10);
        assertThat(adjustment.facts()).allMatch(x->x.costRuleVersionNo().equals(rule.ruleVersionNo()));
        assertThat(f.cost.get(f.actor,"HQ",hq.statementNo())).isEqualTo(confirmed);
        var voided=f.run(()->f.cost.voidStatement(f.actor,"HQ",adjustment.statementNo(),new RevisionCommand(0),"void"));
        assertThat(voided.status()).isEqualTo("VOID");
        assertThat(voided.facts()).isEqualTo(adjustment.facts());
        assertThat(voided.discrepancyMinor()).isZero();
        // Accepted refund identities are permanent: reissuing freed facts must not decode their old snapshots again.
        f.executions.getFirst().setPlanJson("{}");
        var recovered=f.run(()->f.cost.generate(f.actor,"HQ",period,"refund-1-reissued"));
        assertThat(recovered.totalMinor()).isEqualTo(-10);
        f.run(()->f.cost.confirm(f.actor,"HQ",recovered.statementNo(),new RevisionCommand(0),"reissued-confirm"));
        // A newly committed success may carry an older business time; it must not reorder prior rounding.
        f.refund("R2",1,Instant.now().minusSeconds(60).toEpochMilli());
        f.refund("R3",1,Instant.now().toEpochMilli());
        var remaining=f.run(()->f.cost.generate(f.actor,"HQ",period,"refund-rest"));
        assertThat(remaining.totalMinor()).isEqualTo(-23);
        var storeRefund=f.run(()->f.cost.generate(f.actor,"E2",period,"store-refund"));
        assertThat(storeRefund.totalMinor()).isEqualTo(-68);
        assertThat(f.db.queryForObject("SELECT SUM(amount_minor) FROM pmt_brand_cost_fact",Long.class)).isZero();
        assertThat(f.db.queryForObject("SELECT SUM(headquarters_minor) FROM pmt_brand_cost_fact",Long.class)).isZero();
        assertThat(f.db.queryForObject("SELECT SUM(store_minor) FROM pmt_brand_cost_fact",Long.class)).isZero();
        assertThatThrownBy(()->f.run(()->{f.cost.freeze(f.actor,next.ruleVersionNo(),"ACTIVITY","A1","AV1",
                List.of("S2"));return null;})).isInstanceOf(BizException.class);
        var other=new ActivityActor("MAIN","HQ","ACTOR",Set.of("S2"),"M1","OTHER");
        assertThatThrownBy(()->f.cost.get(other,"HQ",hq.statementNo())).isInstanceOf(BizException.class);
        // Only cost/source/statement tables exist: confirmation cannot call or create a payment ledger.
        assertThat(remaining.discrepancyMinor()).isZero();
        f.db.update("UPDATE pmt_brand_cost_fact SET headquarters_minor=headquarters_minor+1,store_minor=store_minor-1 "
                + "WHERE statement_no=? LIMIT 1",remaining.statementNo());
        assertThat(f.cost.get(f.actor,"HQ",remaining.statementNo()).discrepancyMinor()).isPositive();
        assertThatThrownBy(()->f.run(()->f.cost.confirm(f.actor,"HQ",remaining.statementNo(),
                new RevisionCommand(0),"discrepancy"))).isInstanceOf(BizException.class);
    }

    @Test void unprocessedOriginalRefundPlanOwnershipStillConflicts() throws Exception {
        var f=new Fixture();
        var through=Instant.now().plusSeconds(60);
        f.refund("R1",1,Instant.now().toEpochMilli());
        f.executions.getFirst().setPlanJson(
                f.json.writeValueAsString(new RefundPlan("OTHER",List.of(new RefundLine(1,1,200)),0)));
        assertThatThrownBy(()->f.refunds.succeeded("MAIN","SUB1",through,List.of()))
                .isInstanceOfSatisfying(BizException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    /** 柜台单没有合并支付单：币种和付款时间在门店订单上，照样进对账单 */
    @Test void counterOrderWithoutPayGroupIsBilledFromTheStoreOrder() throws Exception {
        var f=new Fixture();
        var draft=f.run(()->f.cost.saveRule(f.actor,new SaveRule("counter",3300,6700),"rule-save"));
        var rule=f.run(()->f.cost.publishRule(f.actor,draft.ruleVersionNo(),0,"rule-publish"));
        f.run(()->{f.cost.freeze(f.actor,rule.ruleVersionNo(),"ACTIVITY","A1","AV1",List.of("S2"));return null;});
        f.db.update("INSERT INTO ord_store_order VALUES('MAIN','SO1',NULL,'TWD',?)",Instant.now().minusSeconds(60).toEpochMilli());
        f.db.update("INSERT INTO ord_item VALUES(1,'MAIN','SO1',1,900,0)");
        f.run(()->{f.cost.captureActivity(new ActivityFact("MAIN","USE1","A1","AV1","SO1","SO1","E2","S2",100));return null;});
        f.run(()->f.cost.generate(f.actor,"HQ",new GenerateStatement(null,Instant.now().plusSeconds(600)),"counter-paid"));
        assertThat(f.db.queryForObject("SELECT SUM(amount_minor) FROM pmt_brand_cost_fact WHERE event_kind='PAID'",Long.class))
                .isEqualTo(100L);
    }

    /** 以前发布的规则、快照标 CNY：TWD 订单照样记账、按 TWD 出账；真用 CNY 付的旧订单单独一张 */
    @Test void legacyCnyRuleAndSnapshotStillBillByTheCurrencyActuallyPaid() throws Exception {
        var f=new Fixture();
        var draft=f.run(()->f.cost.saveRule(f.actor,new SaveRule("legacy",3300,6700),"rule-save"));
        assertThat(draft.currency()).isEqualTo("TWD");
        f.db.update("UPDATE pmt_brand_cost_rule SET currency='CNY'");
        var rule=f.run(()->f.cost.publishRule(f.actor,draft.ruleVersionNo(),0,"rule-publish"));
        assertThat(rule.currency()).isEqualTo("CNY");
        f.run(()->{f.cost.freeze(f.actor,rule.ruleVersionNo(),"ACTIVITY","A1","AV1",List.of("S2"));return null;});
        assertThat(f.db.queryForObject("SELECT currency FROM pmt_brand_cost_snapshot",String.class)).isEqualTo("TWD");
        f.db.update("UPDATE pmt_brand_cost_snapshot SET currency='CNY'");
        long paid=Instant.now().minusSeconds(60).toEpochMilli();
        f.db.update("INSERT INTO ord_store_order VALUES('MAIN','OLD',NULL,'CNY',?),('MAIN','NEW',NULL,'TWD',?)",paid,paid);
        f.db.update("INSERT INTO ord_item VALUES(1,'MAIN','OLD',1,900,0),(2,'MAIN','NEW',1,900,0)");
        f.run(()->{f.cost.captureActivity(new ActivityFact("MAIN","U1","A1","AV1","OLD","OLD","E2","S2",100));return null;});
        f.run(()->{f.cost.captureActivity(new ActivityFact("MAIN","U2","A1","AV1","NEW","NEW","E2","S2",200));return null;});

        var through=Instant.now();
        var current=f.run(()->f.cost.generate(f.actor,"HQ",new GenerateStatement(null,through),"twd"));
        assertThat(current.currency()).isEqualTo("TWD");
        assertThat(current.totalMinor()).isEqualTo(66);
        assertThat(current.facts()).singleElement().extracting(x->x.orderNo()).isEqualTo("NEW");
        var legacy=f.run(()->f.cost.generate(f.actor,"HQ",new GenerateStatement("CNY",through),"cny"));
        assertThat(legacy.currency()).isEqualTo("CNY");
        assertThat(legacy.totalMinor()).isEqualTo(33);
        assertThat(f.run(()->f.cost.confirm(f.actor,"HQ",legacy.statementNo(),new RevisionCommand(0),"confirm")).status())
                .isEqualTo("CONFIRMED");
        assertThatThrownBy(()->f.run(()->f.cost.generate(f.actor,"HQ",new GenerateStatement("USD",through),"usd")))
                .isInstanceOf(BizException.class);
    }

    private static class Fixture {
        final ObjectMapper json=new ObjectMapper();
        final JdbcTemplate db;
        final TransactionTemplate tx;
        final BrandPromotionCostServiceImpl cost;
        final RefundQuantityFactsPortImpl refunds;
        final MarketingCurrency currencies=mock(MarketingCurrency.class);
        /** 退款执行的真源在设计表日志里（CanonicalRefundExecutionJournal）；这里只供已成功的执行。 */
        final List<OrdRefundExecution> executions=new ArrayList<>();
        final ActivityActor actor=new ActivityActor("MAIN","HQ","ACTOR",Set.of("S2"),"M1","B1");
        Fixture() throws Exception {
            var ds=new DriverManagerDataSource(System.getProperty("promotion.cost.mysql.url"),
                    System.getProperty("promotion.cost.mysql.user"),Files.readString(Path.of(
                    System.getProperty("promotion.cost.mysql.password-file"))).trim());
            db=new JdbcTemplate(ds);
            for(String table:List.of("pmt_brand_cost_fact","pmt_brand_cost_statement","pmt_brand_cost_source",
                    "pmt_brand_cost_snapshot","pmt_brand_cost_rule","sys_idempotent",
                    "ord_pay_group","ord_store_order","ord_item"))db.execute("DROP TABLE IF EXISTS "+table);
            String ddl=Files.readString(Path.of("../shop-app/src/main/resources/db/migration/V652__brand_promotion.sql"));
            for(String sql:ddl.split(";"))if(sql.contains("CREATE TABLE pmt_brand_cost_"))
                // 来源表的金额列已改名（V14），核算单和事实表没改
                db.execute(sql.contains("pmt_brand_cost_source")?sql.replace("total_minor","total_amount"):sql);
            db.execute("CREATE TABLE sys_idempotent(id bigint AUTO_INCREMENT PRIMARY KEY,"
                    +"idem_key varchar(128) NOT NULL,"
                    +"endpoint varchar(128) NOT NULL,user_no varchar(64),request_hash varchar(64),result_json text,"
                    +"created_at datetime NOT NULL,expire_at datetime NOT NULL,"
                    +"UNIQUE KEY uk_key_endpoint(idem_key,endpoint))");
            db.execute("CREATE TABLE ord_pay_group(tenant_no varchar(32),pay_group_no varchar(64),currency varchar(8),paid_at bigint)");
            db.execute("CREATE TABLE ord_store_order(tenant_no varchar(32),store_order_no varchar(64),pay_group_no varchar(64),currency varchar(8),paid_at bigint)");
            db.execute("CREATE TABLE ord_item(id bigint,tenant_no varchar(32),store_order_no varchar(64),qty int,amount bigint,deleted int)");
            var config=new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
            config.addMapper(SysIdempotentMapper.class);
            var factory=new MybatisSqlSessionFactoryBean(); factory.setDataSource(ds); factory.setConfiguration(config);
            var mapper=new SqlSessionTemplate(factory.getObject()).getMapper(SysIdempotentMapper.class);
            var manager=new DataSourceTransactionManager(ds); tx=new TransactionTemplate(manager);
            var organization=mock(BrandPromotionScopePort.class);
            when(organization.find("MAIN","M1","B1","HQ")).thenReturn(new BrandPromotionScopePort.Brand("M1","B1",
                    "HQ",1,1,List.of(new BrandPromotionScopePort.Store("S2","E2",1,"BIND",1,"CN"))));
            when(currencies.of("HQ")).thenReturn("TWD");
            var journal=mock(CanonicalRefundExecutionJournal.class);
            when(journal.succeeded(any(),any(),anyLong(),any())).thenAnswer(call->executions.stream()
                    .filter(row->row.getSubOrderNo().equals(call.getArgument(1))
                            && row.getSucceededAt()<=(long)call.getArgument(2)
                            && !((List<?>)call.getArgument(3)).contains(row.getExecutionNo()))
                    .toList());
            refunds=new RefundQuantityFactsPortImpl(json,journal);
            var commands=new ActivityCommandDeduplicator(new RequestIdempotencyPortImpl(mapper,json),json);
            cost=new BrandPromotionCostServiceImpl(manager,organization,commands,json,
                    refunds,currencies);
        }
        <T>T run(Supplier<T> action) { return tx.execute(status->action.get()); }
        void refund(String no,int qty,long at) {
            var row=new OrdRefundExecution();
            row.setExecutionNo(no);
            row.setSubOrderNo("SUB1");
            row.setSucceededAt(at);
            row.setPlanJson(json.writeValueAsString(new RefundPlan("SUB1",List.of(new RefundLine(1,qty,200)),0)));
            executions.add(row);
        }
    }
}
