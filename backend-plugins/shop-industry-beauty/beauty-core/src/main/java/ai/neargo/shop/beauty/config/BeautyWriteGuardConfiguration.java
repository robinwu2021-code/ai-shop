package ai.neargo.shop.beauty.config;

import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;

import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.ObjectMapper;

/** Reuses platform write infrastructure without scanning other business domains or creating an outbox runtime. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
public class BeautyWriteGuardConfiguration {
    /** Standalone fallback stays local; the host retains sole ownership of its Spring Mapper bean. */
    @Bean
    @ConditionalOnMissingBean(RequestIdempotencyPort.class)
    RequestIdempotencyPort beautyRequestIdempotency(
            @Qualifier("sqlSessionFactory") SqlSessionFactory factory, ObjectMapper json) {
        // 统一防重是公共能力，回执表在宿主主库；美业自己的 Mapper 已不走主库，这里直接用宿主主库工厂
        var template = new SqlSessionTemplate(factory);
        var configuration = factory.getConfiguration();
        if (!configuration.hasMapper(SysIdempotentMapper.class)) {
            configuration.addMapper(SysIdempotentMapper.class);
        }
        return new RequestIdempotencyPortImpl(template.getMapper(SysIdempotentMapper.class), json);
    }
}
