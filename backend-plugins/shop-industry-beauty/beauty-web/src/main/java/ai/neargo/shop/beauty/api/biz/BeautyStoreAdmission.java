package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 商家端的美业接口只给服务业门店用（TDD-美业准入兼容与监控 AC2）。按路径挂一处，新加的控制器不用各自再判。
 * 经营类型没填的存量门店放行；没有当前门店的交给各接口自己报。
 */
public final class BeautyStoreAdmission implements HandlerInterceptor {
    public static final String PATHS = "/biz/x/beauty/**";
    /** 平台的经营类型：服务业，美业各子行业都归它。 */
    private static final String SERVICE = "SERVICE";

    private final ObjectProvider<StoreDirectoryPort> directories;

    public BeautyStoreAdmission(ObjectProvider<StoreDirectoryPort> directories) {
        this.directories = directories;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String store = BizContext.current().currentStoreNo();
        // 不存在的地址不在这里拦，让它照常回 404，App 靠这个认出后台版本旧
        if (handler instanceof HandlerMethod && store != null
                && directories.getObject().businessTypeOf(store).filter(type -> !SERVICE.equals(type)).isPresent()) {
            throw BeautyReasons.of(ErrorCode.FORBIDDEN, BeautyReasons.STORE_NOT_BEAUTY);
        }
        return true;
    }
}
