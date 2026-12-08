package ai.neargo.shop.print.api;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintMonitorDtos.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;

import java.math.*;
import java.time.*;
import java.util.*;

/** 打印监控（Pocket《05》6.4、第十五节 R4／R5）：健康汇总与由状态算出的告警。 */
public interface PrintMonitorService {
    GetHealthVO getHealth(GetHealthQuery query, PrintActor actor);

    /** 本店当前告警（最多 200 条），紧急在前。 */
    List<AlertVO> listAlerts(ListAlertsQuery query, PrintActor actor);

    PrintOperation acknowledgeAlert(String alertKey, AcknowledgeAlertReq request, PrintActor actor);
}
