package ai.neargo.shop.numbering.core;

import ai.neargo.shop.numbering.*;
import ai.neargo.shop.numbering.store.*;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods=false)
public class CoreDocumentNumberConfiguration {
    /**
     * 单据号登记表：不配 {@code shop.numbering.register-table} 时用旧库名 {@code core_document_number}（旧全量库、测试库）；
     * n_base（设计 DDL 02-n_common.sql 里叫 {@code sys_document_number}）的部署须显式配上，见 TDD-单据号登记表名可配。
     */
    @Bean("coreDocumentNumbers")
    public JdbcDocumentNumberRepository repository(@Qualifier("transactionManager") PlatformTransactionManager manager,
            @Value("${shop.numbering.register-table:core_document_number}") String registerTable) {
        if(!(manager instanceof DataSourceTransactionManager jdbc))throw new IllegalStateException("Document numbers require a local JDBC transaction manager");
        return new JdbcDocumentNumberRepository(DocumentOwner.CORE,jdbc,registerTable);
    }
    /**
     * 统一号码工具（22 号 D1）：TPA、TRA、MGA、OD、OS 与 Pocket 离线前缀，一个前缀一个全局计数器。
     * 主库上单独开 2 个连接：业务池被事务占满时照样领得到号（TDD-号码生成换CosId §2.5）。
     */
    @Bean
    public CosIdSequences sequenceNumbers(DataSourceProperties properties,
            @Value("${shop.numbering.business-zone:${shop.business-zone:+08:00}}") String zone) {
        var pool=properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setPoolName("numbering");
        pool.setMaximumPoolSize(2);
        pool.setMinimumIdle(0);
        pool.setConnectionTimeout(3000);
        return new CosIdSequences(pool,Clock.system(ZoneId.of(zone)));
    }
    @Bean("coreDocumentNumberGenerator")
    public DocumentNumberGenerator generator(@Qualifier("coreDocumentNumbers") JdbcDocumentNumberRepository repository,
            @Value("${shop.numbering.business-zone:${shop.business-zone:+08:00}}") String zone,
            @Value("${shop.numbering.segment-size:100}") int size, CosIdSequences sequences) {
        return new SegmentDocumentNumberGenerator(repository,new DocumentNumberProperties(ZoneId.of(zone),size),sequences);
    }
    @Bean("coreDocumentNumberCoordinator")
    public DocumentNumberCoordinator coordinator(@Qualifier("coreDocumentNumbers") JdbcDocumentNumberRepository repository,
            @Qualifier("coreDocumentNumberGenerator") DocumentNumberGenerator generator,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        return new DocumentNumberCoordinator(repository,generator,manager);
    }

}
