package ai.neargo.shop.commerce.scenario;

import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import java.util.Map;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;

/**
 * 测试上下文里的模块句柄（ADR-066）：渠道主流程的 Mapper 与事务点名交易句柄，
 * 没有绑定数据源时它就是主库的别名，和应用里一样。会员营销句柄必须显式绑定（主应用不连支付库），
 * 这里绑到与主库同址同账号的数据源，登记器直接沿用主句柄，不另开连接。
 */
@Configuration(proxyBeanMethods = false)
@Import({CommerceModuleHandles.MemberMarketingBinding.class, ModuleDataSourceRegistrar.class})
public class CommerceModuleHandles {

    /** 须排在 {@link ModuleDataSourceRegistrar} 之前：它在登记时读环境。 */
    static final class MemberMarketingBinding implements ImportBeanDefinitionRegistrar, EnvironmentAware {
        private static final String SOURCE = "commerceTestMemberMarketing";

        @Override
        public void setEnvironment(Environment environment) {
            var sources = ((ConfigurableEnvironment) environment).getPropertySources();
            if (sources.contains(SOURCE)) return;
            sources.addLast(new MapPropertySource(SOURCE, Map.of(
                    "shop.modules.member-marketing.datasource", "commerceTestMember",
                    "shop.datasources.commerceTestMember.url", "${spring.datasource.url}",
                    "shop.datasources.commerceTestMember.username", "${spring.datasource.username}",
                    "shop.datasources.commerceTestMember.password", "${spring.datasource.password:}")));
        }
    }
}
