package ai.neargo.shop.beauty.booking.mapper;

import com.baomidou.mybatisplus.core.MybatisXMLLanguageDriver;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.session.Configuration;

/** 预约容量窗口共用同一套条件。单资源时复用静态绑定，多个资源仍交给 MyBatis 展开。 */
public final class BookingWindowDriver extends MybatisXMLLanguageDriver {
    static final String RESOURCES = """
            <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
            """;

    @Override
    public SqlSource createSqlSource(Configuration config, String script, Class<?> parameterType) {
        var many = super.createSqlSource(config, script, parameterType);
        var single = super.createSqlSource(config, script.replace(RESOURCES, "(#{resources[0]}) "), parameterType);
        return parameter -> {
            var resources = ((Map<?, ?>) parameter).get("resources");
            return resources instanceof List<?> list && list.size() == 1
                    ? single.getBoundSql(parameter) : many.getBoundSql(parameter);
        };
    }
}
