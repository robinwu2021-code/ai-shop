package ai.neargo.shop.printing;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.printing.center.support.PrintSupport;
import ai.neargo.shop.printing.center.support.PrintViews;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class UnifiedPrintProjectionTest {
    private static final PrintActor ACTOR=new PrintActor("MAIN","E","S","MERCHANT","A","KEY",
            Set.of("biz:print:reprint","biz:print:extra","biz:print:submit","biz:print:resolve"));

    /** D4 E3：status 记设计词，delivery_stage 记细分阶段；受理不等于出纸。 */
    @Test void statusUsesTheDesignWordsAndTheStageKeepsTheDetail() {
        var row=new PrnJob();
        PrintSupport.stage(row,"ACCEPTED");
        assertThat(row.getStatus()).isEqualTo("SUBMITTED");
        assertThat(row.getDeliveryStage()).isEqualTo("ACCEPTED");
        PrintSupport.stage(row,"COMPLETED");
        assertThat(row.getStatus()).isEqualTo("PRINTED");
        for (var pending : new String[]{"PENDING","RETRY_WAIT","STALE"}) {
            PrintSupport.stage(row,pending);
            assertThat(row.getStatus()).isEqualTo("PENDING");
        }
        PrintSupport.stage(row,"DISPATCHING");
        assertThat(row.getStatus()).isEqualTo("SENDING");
        PrintSupport.stage(row,"PRINTING");
        assertThat(row.getStatus()).isEqualTo("SUBMITTED");
        for (var same : new String[]{"FAILED","UNKNOWN","CANCELLED"}) {
            PrintSupport.stage(row,same);
            assertThat(row.getStatus()).isEqualTo(same);
        }
        assertThatThrownBy(()->PrintSupport.stage(row,"SENT")).isInstanceOf(IllegalArgumentException.class);
    }

    /** 没有请求号的旧式任务只读展示，不给任何动作（D3 Q5，D4 E7 不迁移）。 */
    @Test void aJobWithoutARequestOffersNoActions() {
        var row=new PrnJob(); row.setJobNo("OLD"); row.setDeviceNo("DEVICE");row.setStoreNo("S");
        row.setScene("ORDER_PAID");PrintSupport.stage(row,"COMPLETED");row.setVersion(7L);
        row.setCreatedAt(LocalDateTime.now());row.setUpdatedAt(row.getCreatedAt());
        row.setCopyIndex(1);row.setRequired(1);row.setPriority(0);row.setRetryCount(0);
        var view=PrintViews.job(row,ACTOR);
        assertThat(view.status()).isEqualTo("COMPLETED");
        assertThat(view.printerNo()).isEqualTo("DEVICE");
        assertThat(view.allowedActions()).isEmpty();
        assertThat(view.maxRetryCount()).isZero();
        assertThat(view.revision()).isEqualTo(7L);
    }
}
