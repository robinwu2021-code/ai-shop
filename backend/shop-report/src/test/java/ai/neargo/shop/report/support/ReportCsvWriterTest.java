package ai.neargo.shop.report.support;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.spi.report.ReportContracts.Attribution;
import ai.neargo.shop.spi.report.ReportContracts.MetricFact;
import ai.neargo.shop.spi.report.ReportContracts.MetricValue;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportExportPort.Snapshot;
import ai.neargo.shop.spi.report.ReportQueryPort.Mode;
import ai.neargo.shop.spi.report.ReportQueryPort.Query;
import ai.neargo.shop.spi.report.ReportQueryPort.Result;
import ai.neargo.shop.spi.report.ReportQueryPort.Row;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReportCsvWriterTest {
    @Test void preventsTextFormulaInjectionAndPreservesSignedMinorAmounts() {
        var scope=new Scope("MAIN","E1","=1+1");var date=LocalDate.of(2020,1,1);
        var fact=new MetricFact("ORDER_TRANSACTED_AMOUNT","OPERATING_ORDER_DAY",Attribution.ORIGINAL_ORDER,
                Map.of(),Map.of(),MetricValue.money(-123456789012345678L,"AED"));
        var query=new Query(List.of(scope),date,date.plusDays(1),1,"OPERATING_ORDER_DAY",Set.of(fact.metricCode()),Map.of(),Mode.DAILY,100,"ACTOR");
        var result=new Result(1,List.of(new Row(scope,date,fact)),List.of(),List.of(),true,List.of(scope),date,date.plusDays(1),"DAILY","BUSINESS_DATE",List.of());
        var bytes=ReportCsvWriter.write(new Snapshot(query,result));
        String text=new String(bytes,StandardCharsets.UTF_8);
        assertThat(text).startsWith("\uFEFF").contains("\"'=1+1\"").contains("\"-123456789012345678\"");
        assertThat(text).doesNotContain("\"'-123456789012345678\"");
        assertThat(Digests.sha256Hex(bytes)).hasSize(64);
    }

    /** 整份逐字节固定：导出文件带校验和，格式一个字节都不能变。 */
    @Test void wholeFileIsByteForByteStable() {
        var scope=new Scope("MAIN","E1","@S\"1");var date=LocalDate.of(2020,1,1);
        var fact=new MetricFact("ORDER_TRANSACTED_AMOUNT","OPERATING_ORDER_DAY",Attribution.ORIGINAL_ORDER,
                Map.of("k","a,b 中"),Map.of(),MetricValue.money(-5L,"AED"));
        var query=new Query(List.of(scope),date,date.plusDays(1),1,"OPERATING_ORDER_DAY",Set.of("ORDER_TRANSACTED_AMOUNT"),Map.of(),Mode.DAILY,100,"ACTOR");
        var result=new Result(1,List.of(new Row(scope,date,fact)),List.of(),List.of(),true,List.of(scope),date,date.plusDays(1),"DAILY","BUSINESS_DATE",List.of());
        String text=new String(ReportCsvWriter.write(new Snapshot(query,result)),StandardCharsets.UTF_8);
        assertThat(text).isEqualTo("""
                \uFEFF"rowType","storeNo","businessDate","metricCode","aggregationSet","attribution","dimensions","value","currency","unit","coverage","knownSubtotal","reason"
                "METADATA","","","","","","{""scopes"":[{""tenantNo"":""MAIN"",""entityNo"":""E1"",""storeNo"":""@S\\""1""}],""from"":""2020-01-01"",""to"":""2020-01-02"",""metricVersion"":1,""aggregationSet"":""OPERATING_ORDER_DAY"",""metricCodes"":[""ORDER_TRANSACTED_AMOUNT""],""filters"":{},""mode"":""DAILY"",""limit"":100,""actorNo"":""ACTOR""}","","","","COMPLETE","","[]"
                "METRIC","'@S""1","2020-01-01","ORDER_TRANSACTED_AMOUNT","OPERATING_ORDER_DAY","ORIGINAL_ORDER","{""k"":""a,b 中""}","-5","AED","","COMPLETE","",""
                "PROVENANCE","","","","","","[]","","","","","[]"
                """.replace("\n","\r\n"));
    }
}
