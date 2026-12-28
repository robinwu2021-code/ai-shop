package ai.neargo.shop.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.invoice.entity.IvcInvoiceApplication;
import ai.neargo.shop.invoice.entity.IvcInvoiceApplicationRevision;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

class InvoiceColumnMappingTest {
    @Test
    void managedColumnsAreReadButNeverWrittenByGenericCrud() {
        check(IvcInvoiceApplication.class, "user_no", "issue_mode");
        check(IvcInvoiceApplicationRevision.class, "title_type", "receive_email_mask", "receive_email_ref");
    }

    private static void check(Class<?> type, String... columns) {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), type.getName());
        var table = TableInfoHelper.initTableInfo(assistant, type);
        assertThat(table.getAllSqlSelect().split(",")).as(type.getName()).contains(columns);
        assertThat(table.getAllInsertSqlColumnMaybeIf(null)).doesNotContain(columns);
        assertThat(table.getAllSqlSet(false, null)).doesNotContain(columns);
    }
}
