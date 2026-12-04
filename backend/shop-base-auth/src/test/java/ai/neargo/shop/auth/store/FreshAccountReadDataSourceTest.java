package ai.neargo.shop.auth.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class FreshAccountReadDataSourceTest {
    /** Stand-in for the concrete primary pool type (Hikari in production). */
    interface PrimaryPool extends DataSource {
    }

    @Test
    void unwrapFollowsTheJdbcWrapperContractThroughThePrimaryPool() throws SQLException {
        var primary = mock(PrimaryPool.class);
        when(primary.unwrap(PrimaryPool.class)).thenReturn(primary);
        when(primary.isWrapperFor(PrimaryPool.class)).thenReturn(true);
        var routing = new FreshAccountReadDataSource(primary, mock(DataSource.class));

        assertThat(routing.unwrap(FreshAccountReadDataSource.class)).isSameAs(routing);
        assertThat(routing.isWrapperFor(FreshAccountReadDataSource.class)).isTrue();
        assertThat(routing.unwrap(PrimaryPool.class)).isSameAs(primary);
        assertThat(routing.isWrapperFor(PrimaryPool.class)).isTrue();
    }
}
