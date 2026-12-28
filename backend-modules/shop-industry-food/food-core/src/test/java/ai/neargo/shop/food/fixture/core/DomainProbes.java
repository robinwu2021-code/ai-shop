package ai.neargo.shop.food.fixture.core;

import org.springframework.stereotype.Component;

/** 测试专用组件：模拟宿主直接扫描，不能随生产 jar 交付。 */
public final class DomainProbes {
    private DomainProbes() {
    }

    @Component
    public static class ServiceProbe {
    }

    @Component
    public static class MapperProbe {
    }

    @Component
    public static class JobProbe {
    }
}
