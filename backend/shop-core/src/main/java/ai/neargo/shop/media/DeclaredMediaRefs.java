package ai.neargo.shop.media;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.media.MediaRefDeclaration;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 插件声明的图片引用列（{@link MediaRefDeclaration}）：核心不写死插件表名，按声明的句柄去对应的库确认表在，再交给回收扫描。
 *
 * <p>表在该库不存在就跳过（插件没装、或表在别的库）：扫描器扫一列失败会中止整轮，不能把没有的表交给它。
 */
@Component
public class DeclaredMediaRefs implements MediaRefSource {
    private final ObjectProvider<MediaRefDeclaration> declarations;
    private final DataSource primary;
    private final BeanFactory beans;

    public DeclaredMediaRefs(ObjectProvider<MediaRefDeclaration> declarations, DataSource dataSource,
            BeanFactory beans) {
        this.declarations = declarations;
        this.primary = dataSource;
        this.beans = beans;
    }

    @Override
    public List<MediaRefColumn> columns() {
        var tablesByModule = new HashMap<String, Set<String>>();
        var result = new ArrayList<MediaRefColumn>();
        for (var declaration : declarations.orderedStream().toList()) {
            for (var ref : declaration.refs()) {
                var tables = tablesByModule.computeIfAbsent(ref.module() == null ? "" : ref.module(),
                        module -> tables(module.isEmpty() ? primary
                                : beans.getBean(ModuleDataSources.dataSource(module), DataSource.class)));
                if (!tables.contains(ref.table().toLowerCase(Locale.ROOT))) continue;
                result.add(ref.module() == null
                        ? MediaRefColumn.of(ref.table(), ref.column(), ref.label(), ref.keyColumn())
                        : MediaRefColumn.inModule(ref.module(), ref.table(), ref.column(), ref.label(),
                                ref.keyColumn()));
            }
        }
        return List.copyOf(result);
    }

    private static Set<String> tables(DataSource source) {
        var tables = new HashSet<String>();
        try (var connection = source.getConnection();
                var rows = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(),
                        "%", new String[]{"TABLE"})) {
            // Enumerate and compare exact names: '_' in a table-pattern argument is a wildcard.
            while (rows.next()) tables.add(rows.getString("TABLE_NAME").toLowerCase(Locale.ROOT));
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot determine declared media reference tables", failure);
        }
        return tables;
    }
}
