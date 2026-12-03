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
 * 交易句柄（{@link TradeTableMapper}）查门店交易库的设计表，缺表或缺列拒绝启动。
 *
 * <p>过渡的预约操作表 {@value #OPERATION_TABLE} 也在交易库，但只告警、不拒绝启动（用户 2026-11-29：它属防重，暂不处理）。
 * 缺它时美业照常装配，新约、改约、取消在写操作表时失败。
 */
public final class BeautySchemaCheck {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BeautySchemaCheck.class);
    static final String OPERATION_TABLE = "bty_appointment_operation";

    private BeautySchemaCheck() {}

    public static void verify(DataSource trade, DataSource industry) {
        BeautyIndustrySchemaCheck.verify(industry);
        Map<String, Class<?>> design = entities(TradeTableMapper.class);
        Class<?> operation = design.remove(OPERATION_TABLE);
        check(trade, design, "trade", "bind shop.modules.trade to the store trade database");
        if (operation == null) return;
        try {
            check(trade, Map.of(OPERATION_TABLE, operation), "trade", "the store trade database");
        } catch (IllegalStateException missing) {
            log.warn("美业预约操作表不在门店交易库，新约、改约、取消不可用（防重暂缓）：{}", missing.getMessage());
        }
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
