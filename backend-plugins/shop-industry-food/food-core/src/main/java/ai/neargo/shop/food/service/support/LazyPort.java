package ai.neargo.shop.food.service.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 商品模块的写端口在首次调用时才取：餐饮单独部署时没有商品模块，不能因此起不来。
 * 取不到就抛，不当成「没有数据」。
 */
public final class LazyPort {
    private LazyPort() { }

    public static <T> T of(Class<T> type, ObjectProvider<T> provider) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "LazyPort[" + type.getSimpleName() + "]";
                };
            }
            T target = provider.getIfAvailable();
            if (target == null) {
                throw new IllegalStateException(type.getSimpleName() + " requires the product module");
            }
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }
}
