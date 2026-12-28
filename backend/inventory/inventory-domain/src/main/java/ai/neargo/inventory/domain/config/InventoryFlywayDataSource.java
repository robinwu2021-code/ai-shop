package ai.neargo.inventory.domain.config;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.sql.DataSource;
import tools.jackson.databind.json.JsonMapper;

/** MySQL migration-only collation adaptation; original resources and business connections stay intact. */
public final class InventoryFlywayDataSource extends DelegatingDataSource {
    // V17 列和表必须与库存身份契约使用同一排序规则。
    private static final Collations OWNER = Collations.load();

    private record Collations(String source, String target) {
        static Collations load() {
            try (var stream = InventoryFlywayDataSource.class.getResourceAsStream(
                    "/META-INF/shop/inventory-execution-retention-schema.json")) {
                var contract = JsonMapper.builder().build().readTree(stream);
                String source = contract.required("ownerCollation").asString();
                String target = contract.required("mysqlOwnerCollation").asString();
                if (!source.matches("utf8mb4_[a-z0-9_]+") || !target.matches("utf8mb4_[a-z0-9_]+")) {
                    throw new IllegalStateException("Invalid inventory owner collation");
                }
                return new Collations(source, target);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Cannot load inventory owner collations", e);
            }
        }
    }

    // Quoted text and comments are matched first so only an SQL COLLATE token changes.
    private static final Pattern COLLATION = Pattern.compile(
            "'(?:''|\\\\.|[^'\\\\])*'|\"(?:\"\"|\\\\.|[^\"\\\\])*\"|`(?:``|[^`])*`"
                    + "|/\\*[\\s\\S]*?\\*/|--[^\\r\\n]*|#[^\\r\\n]*"
                    + "|(\\bCOLLATE\\s*=?\\s*)" + Pattern.quote(OWNER.source()) + "\\b", Pattern.CASE_INSENSITIVE);

    public InventoryFlywayDataSource(DataSource delegate) {
        super(delegate);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return adapt(super.getConnection());
    }

    @Override
    public Connection getConnection(String user, String password) throws SQLException {
        return adapt(super.getConnection(user, password));
    }

    private static Connection adapt(Connection connection) throws SQLException {
        try {
            var metadata = connection.getMetaData();
            String engine =
                    (metadata.getDatabaseProductName() + " " + metadata.getDatabaseProductVersion())
                            .toLowerCase(Locale.ROOT);
            if (!engine.startsWith("mysql ") || engine.contains("mariadb")) return connection;
            return (Connection)
                    Proxy.newProxyInstance(
                            Connection.class.getClassLoader(),
                            new Class<?>[] {Connection.class},
                            (proxy, method, args) -> {
                                Object[] effective = args;
                                if ((method.getName().equals("prepareStatement")
                                                || method.getName().equals("prepareCall"))
                                        && args != null
                                        && args.length > 0
                                        && args[0] instanceof String sql) {
                                    effective = args.clone();
                                    effective[0] = rewrite(sql);
                                }
                                Object result = invoke(connection, method, effective);
                                if (result instanceof Statement statement
                                        && (method.getName().equals("createStatement")
                                                || method.getName().equals("prepareStatement")
                                                || method.getName().equals("prepareCall")))
                                    return statement(statement);
                                return result;
                            });
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.close();
            } catch (SQLException close) {
                failure.addSuppressed(close);
            }
            throw failure;
        }
    }

    private static Object statement(Statement statement) {
        Class<?> type =
                statement instanceof CallableStatement
                        ? CallableStatement.class
                        : statement instanceof PreparedStatement
                                ? PreparedStatement.class
                                : Statement.class;
        return Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> {
                    Object[] effective = args;
                    if (args != null
                            && args.length > 0
                            && args[0] instanceof String sql
                            && (method.getName().startsWith("execute")
                                    || method.getName().equals("addBatch"))) {
                        effective = args.clone();
                        effective[0] = rewrite(sql);
                    }
                    return invoke(statement, method, effective);
                });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    static String rewrite(String sql) {
        var matcher = COLLATION.matcher(sql);
        var result = new StringBuilder();
        while (matcher.find()) {
            String replacement = matcher.group(1) == null ? matcher.group()
                    : matcher.group(1) + OWNER.target();
            matcher.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        return matcher.appendTail(result).toString();
    }
}
