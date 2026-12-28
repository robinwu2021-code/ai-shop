package ai.neargo.shop;

import ai.neargo.shop.svc.ConfigServiceLocator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/**
 * ai-shop 服务端（模块化单体形态）。
 *
 * <p>三端同一进程：{@code /mp/**}(C 端) · {@code /biz/**}(B 端) · {@code /ops/**}(平台端)。
 * 拆微服务时新增 {@code shop-app-xxx} 启动模块，只改依赖列表，本类与业务代码不动。
 */
@SpringBootApplication
@EnableConfigurationProperties(ConfigServiceLocator.class)
@ComponentScan(excludeFilters = {
        @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
        @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
        @ComponentScan.Filter(type = FilterType.REGEX, pattern = "ai\\.neargo\\.shop\\.(food|beauty|commerce|retail\\.commerce)\\..*")
})
public class ShopApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShopApplication.class, args);
    }
}
