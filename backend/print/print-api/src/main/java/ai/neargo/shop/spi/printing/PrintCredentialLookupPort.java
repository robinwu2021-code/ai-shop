package ai.neargo.shop.spi.printing;

import ai.neargo.shop.print.api.*;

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

/** 投递、查单时按凭据引用取明文凭据（只在内存里用，用完即弃）；凭据存于平台保险库（D4 E6）。 */
public interface PrintCredentialLookupPort {
    Map<String, String> open(PrintScope scope, String credentialRef);
}
