package ai.neargo.shop.food.config;

import ai.neargo.shop.spi.media.MediaRefDeclaration;
import ai.neargo.shop.spi.media.MediaRefDeclaration.Ref;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 餐饮的图片引用列，交给平台图片回收。放在 food-web 且不设环境、开关条件：
 * 平台进程不论嵌入还是独立部署餐饮都装载 food-web，回收任务在哪个环境跑都要认得这些引用。
 * 配置发布修订走行业句柄；菜品展示图片在商品的行业档案里，由商品模块声明。
 */
@AutoConfiguration
public class FoodMediaRefAutoConfiguration {
    static final List<Ref> REFS = List.of(
            new Ref("industry", "ind_config_revision", "definition_snapshot", "餐饮配置 · 历史图片", "policy_version_no"));

    @Bean
    public MediaRefDeclaration foodMediaRefDeclaration() {
        return () -> REFS;
    }
}
