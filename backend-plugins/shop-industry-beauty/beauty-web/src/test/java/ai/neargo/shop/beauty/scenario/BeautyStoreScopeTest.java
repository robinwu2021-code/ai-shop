package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.beauty.api.biz.BizServiceAftersaleController;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/** 商家端每个接口都要收请求指定的门店，交给门店范围核对：漏收的接口核不出跨店（TDD-美业关键动作审计与金额权限）。 */
class BeautyStoreScopeTest {
    @Test
    void everyMerchantEndpointTakesTheRequestedStore() throws Exception {
        String folder = "classpath*:" + BizServiceAftersaleController.class.getPackageName().replace('.', '/');
        List<Method> endpoints = new ArrayList<>();
        for (var file : new PathMatchingResourcePatternResolver().getResources(folder + "/Biz*Controller.class")) {
            Arrays.stream(Class.forName(BizServiceAftersaleController.class.getPackageName() + "."
                            + file.getFilename().replace(".class", "")).getDeclaredMethods())
                    .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
                    .forEach(endpoints::add);
        }
        assertThat(endpoints).hasSizeGreaterThan(40).allMatch(BeautyStoreScopeTest::takesStore);
    }

    private static boolean takesStore(Method method) {
        return Arrays.stream(method.getParameters()).map(parameter -> parameter.getAnnotation(RequestHeader.class))
                .anyMatch(header -> header != null && BizContextFilter.STORE_HEADER.equals(header.value()));
    }
}
