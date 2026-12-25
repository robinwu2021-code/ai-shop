package ai.neargo.shop.numbering.core;

import ai.neargo.shop.numbering.store.CosIdSequences;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class CoreDocumentNumberConfiguration {
    /**
     * 统一发号工具（22 号 D1），能发的号见 {@link ai.neargo.shop.numbering.BizNumber}。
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
}
