package ai.neargo.shop.beauty.config;

import ai.neargo.shop.spi.media.MediaRefDeclaration;
import ai.neargo.shop.spi.media.MediaRefDeclaration.Ref;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 美业的图片引用列，交给平台图片回收：漏了它，售后照片会被当成没人引用的图删掉。
 * 放在 beauty-web 且不设环境、开关条件，回收任务在哪个环境跑都认得。
 */
@AutoConfiguration
public class BeautyMediaRefAutoConfiguration {
    static final List<Ref> REFS = List.of(
            new Ref("industry", "bty_service_aftersale", "images", "美业服务售后 · 照片", "aftersale_no"));

    @Bean
    public MediaRefDeclaration beautyMediaRefDeclaration() {
        return () -> REFS;
    }
}
