package ai.neargo.shop.beauty.scenario;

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
 * 测试上下文里的模块句柄（ADR-066）：美业的交易侧点名交易句柄，
 * 没有绑定数据源时它就是测试里手工注册的那几个主库 bean 的别名，和应用里一样。
 *
 * <p>会员营销句柄必须显式绑定（778f7bc4a，主应用不连支付库）。美业不用它，测试里把它绑到与主库同址的数据源：
 * 注册器认出同址同账号，只登记主库那组 bean 的别名、不另开池。测试自己配了的以测试为准（本源排在最后）。
 */
@Configuration(proxyBeanMethods = false)
@Import({BeautyModuleHandles.MemberMarketingBinding.class, ModuleDataSourceRegistrar.class})
public class BeautyModuleHandles {

    /** 须排在 {@link ModuleDataSourceRegistrar} 之前：它在登记时读环境。 */
    static final class MemberMarketingBinding implements ImportBeanDefinitionRegistrar, EnvironmentAware {
        private static final String SOURCE = "beautyTestMemberMarketing";

        @Override
        public void setEnvironment(Environment environment) {
            var sources = ((ConfigurableEnvironment) environment).getPropertySources();
            if (sources.contains(SOURCE)) return;
            // 只注册 bean、不配主库地址的装配测试也要同址：给主库地址一个仅在缺省时生效的占位值
            sources.addLast(new MapPropertySource(SOURCE, Map.of(
                    "spring.datasource.url", "jdbc:h2:mem:beauty_wiring;MODE=MySQL",
                    "spring.datasource.username", "sa",
                    "shop.modules.member-marketing.datasource", "beautyTestMember",
                    "shop.datasources.beautyTestMember.url", "${spring.datasource.url}",
                    "shop.datasources.beautyTestMember.username", "${spring.datasource.username}",
                    "shop.datasources.beautyTestMember.password", "${spring.datasource.password:}")));
        }
    }
}
