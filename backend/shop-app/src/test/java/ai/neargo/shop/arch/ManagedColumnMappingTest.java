package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.inventory.domain.entity.InvDispatchClaim;
import ai.neargo.inventory.domain.entity.InvStockEpisode;
import ai.neargo.shop.media.SysMediaAsset;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.pay.channel.entity.SysPayChannel;
import ai.neargo.shop.printing.center.persistence.entity.PrnExportTask;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

class ManagedColumnMappingTest {
    @Test
    void managedColumnsAreReadButNeverWrittenByGenericCrud() {
        check(InvDispatchClaim.class, "active_dispatch_id");
        check(InvStockEpisode.class, "open_serial_id");
        check(MbrMemberStore.class, "remark", "advisor_actor_no", "last_seen_at", "legacy_member_store_id");
        check(SysPayChannel.class, "callback_style", "sandbox_host", "prod_host", "supports_statement");
        check(PrnExportTask.class, "storage_provider_code", "storage_location_ref");
        check(SysMediaAsset.class, "storage_provider_code", "storage_location_ref");
        check(MchEntity.class, "ownership_change_no");
        check(MchStore.class, "ownership_change_no");
    }

    private static void check(Class<?> type, String... columns) {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), type.getName());
        var table = TableInfoHelper.initTableInfo(assistant, type);
        assertThat(table.getAllSqlSelect().split(",")).as(type.getName()).contains(columns);
        assertThat(table.getAllInsertSqlColumnMaybeIf(null)).doesNotContain(columns);
        assertThat(table.getAllSqlSet(false, null)).doesNotContain(columns);
    }
}
