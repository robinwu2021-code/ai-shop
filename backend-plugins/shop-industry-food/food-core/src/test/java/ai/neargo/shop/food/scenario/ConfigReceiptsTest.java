package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** 业务在商品库、操作记录在行业库：两个库各一个事务，记录跟着业务走。 */
class ConfigReceiptsTest {
    private JdbcTemplate industry;
    private JdbcTemplate product;
    private TransactionTemplate industryTx;
    private TransactionTemplate productTx;
    private ConfigReceipts receipts;

    @BeforeEach
    void databases() throws Exception {
        DataSource industrySource = h2(), productSource = h2();
        industry = new JdbcTemplate(industrySource);
        product = new JdbcTemplate(productSource);
        ReceiptTable.create(industry);
        product.execute("CREATE TABLE draft (version INT)");
        product.update("INSERT INTO draft VALUES (0)");
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(OperationReceiptMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(industrySource);
        factory.setConfiguration(configuration);
        var industryManager = new DataSourceTransactionManager(industrySource);
        industryTx = new TransactionTemplate(industryManager);
        productTx = new TransactionTemplate(new DataSourceTransactionManager(productSource));
        receipts = new ConfigReceipts(
                new SqlSessionTemplate(factory.getObject()).getMapper(OperationReceiptMapper.class), industryManager);
    }

    @Test
    void theReceiptStaysWithTheCommittedCommandAndGoesWithTheRolledBackOne() {
        productTx.executeWithoutResult(tx -> save("OP1", "first"));
        assertThat(operations()).isEqualTo("OP1");
        assertThatThrownBy(() -> productTx.executeWithoutResult(tx -> {
            save("OP2", "second");
            throw new IllegalStateException("after-receipt");
        })).hasMessage("after-receipt");
        assertThat(operations()).isEqualTo("OP1");
        assertThat(product.queryForObject("SELECT version FROM draft", Integer.class)).isOne();
    }

    /** 进程在记录提交后、业务提交前断掉：留下的那条不能挡住同一请求重试。 */
    @Test
    void aRetryReplacesTheReceiptLeftByAnInterruptedCommand() {
        industryTx.executeWithoutResult(tx -> receipts.record(receipt("LEFT", "same")));
        productTx.executeWithoutResult(tx -> save("OP1", "same"));
        assertThat(operations()).isEqualTo("OP1");
    }

    @Test
    void insideAnIndustryTransactionTheReceiptIsAtomicAndASecondOneIsRefused() {
        assertThatThrownBy(() -> industryTx.executeWithoutResult(tx -> {
            receipts.record(receipt("OP1", "same"));
            receipts.record(receipt("OP2", "same"));
        })).isInstanceOf(DuplicateKeyException.class);
        assertThat(industry.queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isZero();
    }

    private void save(String operation, String request) {
        product.update("UPDATE draft SET version = version + 1");
        receipts.record(receipt(operation, request));
    }

    private String operations() {
        return industry.queryForObject("SELECT operation_no FROM fnb_operation_receipt", String.class);
    }

    private static FnbOperationReceipt receipt(String operation, String request) {
        var row = new FnbOperationReceipt();
        row.setEntityNo("E");
        row.setStoreNo("A");
        row.setOperationNo(operation);
        row.setObjectType("MENU");
        row.setObjectNo("M");
        row.setAction("DISABLE_MENU");
        row.setRequestNo(request);
        row.setOperatorNo("actor");
        return row;
    }

    private static DataSource h2() {
        return new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    }
}
