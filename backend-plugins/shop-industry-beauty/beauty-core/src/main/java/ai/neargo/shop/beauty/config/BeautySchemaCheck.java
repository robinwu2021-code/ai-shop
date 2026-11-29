package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.lang.reflect.ParameterizedType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/**
 * 启动核对（TDD-美业域迁移新库第 15 项）：美业每个 Mapper 的实体，在它所属句柄指向的库上按实体全部列查一次。
 * 行业句柄（{@link IndustryTableMapper}）沿用 {@link BeautyIndustrySchemaCheck}；交易句柄（{@link TradeTableMapper}）
 * 查门店交易库的设计表；其余 Mapper 在主库（目前只有预约操作，随 4-7、4-8 退役）。
 * 不再要求主库有美业私有迁移建的任何表——结构由各库的部署脚本负责。
 *
 * <p>主库这一项只告警、不拒绝启动（用户 2026-11-29：预约操作表属防重，暂不处理）。缺它时美业照常装配，
 * 新约、改约、取消在写操作表时失败；交易、行业两个句柄仍逐列核对，缺表或缺列拒绝启动。
 */
public final class BeautySchemaCheck {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BeautySchemaCheck.class);

    private BeautySchemaCheck() {}

    public static void verify(DataSource primary, DataSource trade, DataSource industry) {
        BeautyIndustrySchemaCheck.verify(industry);
        check(trade, entities(TradeTableMapper.class), "trade",
                "bind shop.modules.trade to the store trade database");
        try {
            check(primary, primaryEntities(), "primary", "the primary datasource");
        } catch (IllegalStateException missing) {
            log.warn("美业预约操作表不在主库，新约、改约、取消不可用（防重暂缓）：{}", missing.getMessage());
        }
    }

    /** 交易句柄下的实体，按表名。 */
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

    /** 主库句柄：既不是交易也不是行业标记的 Mapper。 */
    static Map<String, Class<?>> primaryEntities() {
        Map<String, Class<?>> result = new LinkedHashMap<>();
        for (Class<?> mapper : BeautyMappers.class.getDeclaredClasses()) {
            if (!BaseMapper.class.isAssignableFrom(mapper) || TradeTableMapper.class.isAssignableFrom(mapper)
                    || IndustryTableMapper.class.isAssignableFrom(mapper)) continue;
            for (var generic : mapper.getGenericInterfaces())
                if (generic instanceof ParameterizedType type && type.getRawType() == BaseMapper.class)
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
