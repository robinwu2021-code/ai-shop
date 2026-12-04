package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import com.baomidou.mybatisplus.annotation.TableName;

import java.lang.reflect.ParameterizedType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/**
 * 启动核对（TDD-美业域迁移新库第 15 项、TDD-美业清理旧库链接与旧代码 AC3）：美业每个 Mapper 的实体，在它所属句柄指向的库上
 * 按实体全部列查一次。美业只连两个库：行业句柄（{@link IndustryTableMapper}）沿用 {@link BeautyIndustrySchemaCheck}；
 * 交易句柄（{@link TradeTableMapper}）查门店交易库的设计表，缺表或缺列拒绝启动。 预约三表与防重已收进行业库（TDD-美业预约收口行业库 B3）。
 */
public final class BeautySchemaCheck {

    private BeautySchemaCheck() {}

    public static void verify(DataSource trade, DataSource industry) {
        BeautyIndustrySchemaCheck.verify(industry);
        Map<String, Class<?>> design = entities(TradeTableMapper.class);
        if (!design.isEmpty()) check(trade, design, "trade", "bind shop.modules.trade to the store trade database");
    }

    /** 某个句柄下的实体，按表名。 */
    static Map<String, Class<?>> entities(Class<?> marker) {
        Map<String, Class<?>> result = new LinkedHashMap<>();
        for (Class<?> mapper : BeautyMappers.class.getDeclaredClasses()) {
            if (!marker.isAssignableFrom(mapper)) continue;
            for (var generic : mapper.getGenericInterfaces())
                if (generic instanceof ParameterizedType type && type.getRawType() == marker)
                    put(result, (Class<?>) type.getActualTypeArguments()[0]);
        }
        return result;
    }

    private static void put(Map<String, Class<?>> result, Class<?> entity) {
        TableName table = entity.getAnnotation(TableName.class);
        if (table != null) result.put(table.value(), entity);
    }

    private static void check(DataSource source, Map<String, Class<?>> entities, String handle, String hint) {
        List<String> failures = new ArrayList<>();
        try (Connection connection = source.getConnection(); var statement = connection.createStatement()) {
            for (var entry : entities.entrySet()) {
                try {
                    statement.executeQuery("SELECT " + String.join(",", BeautyIndustrySchemaCheck.columns(entry.getValue()))
                            + " FROM " + entry.getKey() + " WHERE 1=0").close();
                } catch (SQLException missing) {
                    failures.add(entry.getKey() + ": " + missing.getMessage());
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot inspect the beauty " + handle + " datasource", ex);
        }
        if (!failures.isEmpty())
            throw new IllegalStateException("Beauty " + handle + " tables missing or different (" + hint + "): "
                    + String.join("; ", failures));
    }
}
