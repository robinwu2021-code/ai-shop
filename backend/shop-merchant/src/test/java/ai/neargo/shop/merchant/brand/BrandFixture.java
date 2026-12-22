package ai.neargo.shop.merchant.brand;

import ai.neargo.shop.merchant.brand.impl.ManagementScopeServiceImpl;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;

class BrandFixture {
    final JdbcTemplate jdbc;
    final ManagementRepository repo;
    final InMemoryJournal journal = new InMemoryJournal();
    final ManagementScopeService scopes;
    /** 顶替 near-pay：按夹具里的收款商户表回答 */
    final CollectingMerchants collecting = org.mockito.Mockito.mock(CollectingMerchants.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    final ManagementModels.Actor owner = new ManagementModels.Actor("MAIN", "MCH:MA1");
    final ManagementModels.Actor other = new ManagementModels.Actor("MAIN", "MCH:MA2");
    BrandFixture() throws Exception {
        String mysql=System.getProperty("p1.mysql.url");
        if(mysql!=null&&!mysql.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/p1_brand_[0-9_]+\\?.*"))throw new IllegalArgumentException("Only isolated P1 MySQL test databases are allowed");
        var ds = mysql==null?new DriverManagerDataSource("jdbc:h2:mem:brand-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""):new DriverManagerDataSource(mysql,System.getProperty("p1.mysql.user"),Files.readString(Path.of(System.getProperty("p1.mysql.password-file"))).trim());
        jdbc = new JdbcTemplate(ds);
        var ddl = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(ds.getConnection(),true));
        if(mysql!=null)for(String table:List.of("mch_brand_change","mch_brand_store_binding","mch_brand","mch_management_grant","mch_management_space","core_document_number","sys_sequence","sys_outbox","mch_management_command","mch_payment_merchant","mch_store","mch_entity","mch_account"))jdbc.execute("DROP TABLE IF EXISTS "+table);
        var sql=Files.readString(Path.of("../shop-app/src/main/resources/db/migration/V544__brand_management_organization.sql"));
        if(mysql==null)sql=sql.replace("CASE WHEN status IN ('CHECKED','PREPARING') THEN store_no ELSE NULL END", "CASE WHEN status='CHECKED' THEN store_no WHEN status='PREPARING' THEN store_no ELSE NULL END").replace(" STORED", "").replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_520_ci", "");
        sql=sql.replaceAll("(?m)^--.*$", "");
        if(mysql==null)sql=sql.replace("CHECK (status IN ('PREPARING','ACTIVE','ENDED'))", "CHECK (CASE WHEN status='PREPARING' THEN TRUE WHEN status='ACTIVE' THEN TRUE WHEN status='ENDED' THEN TRUE ELSE FALSE END)");
        for(var part:sql.split(";")) if(!part.isBlank()) {
            var matcher=java.util.regex.Pattern.compile("CREATE TABLE ([a-z_]+)").matcher(part);
            if(mysql==null&&matcher.find())part=part.replace("KEY uk_", "KEY "+matcher.group(1)+"_uk_").replace("KEY ix_", "KEY "+matcher.group(1)+"_ix_");
            ddl.execute(part);
        }
        // 平台基础库换表第 2 步 G：管理空间、管理授权、品牌、品牌门店绑定换成新库结构（取平台测试建表脚本里的定义）；
        // 命令日志新库不建，重放与变更历史走统一防重、统一审计（这里用内存实现）；品牌变更单不进新库（入退连锁当场生效）；
        // 门店权益时间片供入连锁准入读（TDD「连锁按权益准入」）
        for(String old:List.of("mch_management_grant","mch_management_space","mch_brand","mch_brand_change","mch_brand_store_binding","mch_chain","mch_chain_store","mch_settlement_designation"))jdbc.execute("DROP TABLE IF EXISTS "+old);
        String platform=Files.readString(Path.of("../shop-app/src/test/resources/schema-platform-test.sql"));
        for(String table:List.of("mch_group","mch_grant","mch_brand","mch_chain","mch_chain_store","mch_settlement_designation","mch_brand_financial_change","mch_store_end_grant","mch_store_group","mch_store_group_member")){
            var m=java.util.regex.Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS "+table+" \\(.*?\n\\);").matcher(platform);
            if(!m.find())throw new IllegalStateException("平台测试建表脚本里没有 "+table);
            jdbc.execute(m.group());
        }
        jdbc.execute("CREATE TABLE mch_account(tenant_no varchar(32),mch_account_no varchar(64),login_no varchar(64),entity_no varchar(64),display_name varchar(64),is_owner boolean,status varchar(24),deleted int default 0)");
        jdbc.execute("CREATE TABLE mch_entity(id bigint auto_increment primary key,version bigint default 0,tenant_no varchar(32),entity_no varchar(64),name varchar(100),status varchar(24),management_no varchar(64),ownership_change_no varchar(64),deleted int default 0)");
        jdbc.execute("CREATE TABLE mch_store(id bigint auto_increment primary key,tenant_no varchar(32),store_no varchar(64),entity_no varchar(64),name varchar(100),status varchar(24),commerce_model varchar(16),version bigint default 0,deleted int default 0,business_state varchar(8) DEFAULT 'OPEN',pause_reason varchar(16),offline_violation_no varchar(32),plan_suspended tinyint DEFAULT 0,accepting_orders tinyint GENERATED ALWAYS AS (CASE WHEN status='ACTIVE' AND business_state='OPEN' AND offline_violation_no IS NULL AND COALESCE(plan_suspended,0)=0 AND COALESCE(deleted,0)=0 THEN 1 ELSE 0 END))");
        jdbc.execute("CREATE TABLE mch_payment_merchant(tenant_no varchar(32),pay_merchant_no varchar(64),entity_no varchar(64),store_no varchar(64),pay_channel varchar(24),apply_status varchar(24),pay_methods varchar(255),deleted int default 0)");
        jdbc.execute("CREATE TABLE sys_outbox(id bigint auto_increment primary key,event_no varchar(64),source_system varchar(32),source_event_no varchar(64),aggregate_type varchar(32),aggregate_id varchar(64),event_type varchar(64),payload longtext,status varchar(24),created_at timestamp,UNIQUE(source_system,source_event_no))");
        jdbc.update("INSERT INTO mch_account VALUES('MAIN','MA1','U1','E1','老板',true,'ACTIVE',0),('MAIN','MA2','U2','E2','另一老板',true,'ACTIVE',0),('MAIN','MA3',NULL,'E1','店员',false,'ACTIVE',0)");
        jdbc.update("INSERT INTO mch_entity(tenant_no,entity_no,name,status,deleted) VALUES('MAIN','E1','甲主体','ACTIVE',0),('MAIN','E2','乙主体','ACTIVE',0)");
        jdbc.update("INSERT INTO mch_store(tenant_no,store_no,entity_no,name,status) VALUES('MAIN','S1','E1','甲店','ACTIVE'),('MAIN','S2','E2','乙店','ACTIVE')");
        org.mockito.Mockito.doAnswer(i->paymentRows(i.getArgument(0),false)).when(collecting).all(org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.doAnswer(i->paymentRows(i.getArgument(0),true)).when(collecting).active(org.mockito.ArgumentMatchers.anyString());
        repo = new ManagementRepository(jdbc,new DataSourceTransactionManager(ds),new ObjectMapper(),journal,journal);
        scopes = new ManagementScopeServiceImpl(repo,collecting);
    }
    private List<MchPaymentMerchant> paymentRows(String entity,boolean activeOnly) {
        return jdbc.query("SELECT * FROM mch_payment_merchant WHERE entity_no=? AND deleted=0"+(activeOnly?" AND apply_status='ACTIVE'":""),(rs,i)->{
            var row=new MchPaymentMerchant();row.setEntityNo(rs.getString("entity_no"));row.setStoreNo(rs.getString("store_no"));row.setPayMerchantNo(rs.getString("pay_merchant_no"));
            row.setPayChannel(rs.getString("pay_channel"));row.setApplyStatus(rs.getString("apply_status"));row.setPayMethods(rs.getString("pay_methods"));return row;
        },entity);
    }
    ai.neargo.shop.numbering.store.DocumentNumberCoordinator numbers() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_sequence(seq_name varchar(64) primary key,next_value bigint default 0,updated_at timestamp default CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS core_document_number(id bigint auto_increment primary key,tenant_no varchar(64),document_type varchar(40),source_system varchar(32),source_resource_type varchar(64),source_no varchar(128),document_no varchar(32) UNIQUE,business_date date,created_at timestamp default CURRENT_TIMESTAMP,UNIQUE(tenant_no,document_type,source_system,source_resource_type,source_no))");
        var manager=new DataSourceTransactionManager(java.util.Objects.requireNonNull(jdbc.getDataSource()));
        var store=new ai.neargo.shop.numbering.store.JdbcDocumentNumberRepository(ai.neargo.shop.numbering.DocumentOwner.CORE,manager);
        var gen=new ai.neargo.shop.numbering.store.SegmentDocumentNumberGenerator(store,new ai.neargo.shop.numbering.store.DocumentNumberProperties(ZoneId.of("Asia/Shanghai"),10));
        return new ai.neargo.shop.numbering.store.DocumentNumberCoordinator(store,gen,manager);
    }
    /** 建一个连锁：先建品牌，再以 E1 做连锁主体（E1 回填到本集团） */
    Map<String,Object> chain(ai.neargo.shop.merchant.chain.ChainService chains,String m,String name) {
        var brands=new ai.neargo.shop.merchant.brand.impl.BrandServiceImpl(repo,scopes);
        var brand=brands.create(owner,new ManagementModels.BrandCreate(m,name+"品牌",null,"ACTIVE"),"brand-"+name);
        jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no='E1'",m);
        return chains.create(owner,new ManagementModels.ChainCreate(m,name,no(brand,"brandNo"),"E1"),"chain-"+name);
    }
    ai.neargo.shop.merchant.chain.ChainService chains() {
        return new ai.neargo.shop.merchant.chain.impl.ChainServiceImpl(repo,scopes,new ManagementTokenCodec("0123456789abcdefghijklmnopqrstuvwxyz-secret",repo.json),
            (a,e,s)->new ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort.Impact(true,false,0,0,0,0),numbers());
    }
    /** 储值、营销仍按「品牌号」入参，值是连锁号（迁移后连锁号 == 原品牌号） */
    String chainNo(String m,String name) { return no(chain(chains(),m,name),"chainNo"); }
    Map<String,Object> space() { return scopes.create(owner,"经营管理","MA1","boot-1"); }
    String no(Map<String,Object> row,String key) { return String.valueOf(row.get(key)); }
}
