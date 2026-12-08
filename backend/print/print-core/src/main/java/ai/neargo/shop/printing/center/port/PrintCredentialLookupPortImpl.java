package ai.neargo.shop.printing.center.port;

import ai.neargo.shop.spi.printing.*;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintCredentialLookupPortImpl implements PrintCredentialLookupPort {
    private final PrinterMapper printers;
    private final AttemptMapper attempts;
    private final PrintCredentialVault vault;

    public PrintCredentialLookupPortImpl(PrinterMapper p, AttemptMapper at, PrintCredentialVault v) {
        printers = p;
        attempts = at;
        vault = v;
    }

    /**
     * 引用是打印机当前的凭据，或某次投递当时记下的旧凭据（换过凭据后查旧单）；密文都封给这台打印机。
     */
    public Map<String, String> open(PrintScope s, String ref) {
        require(ref != null, "print.credentialUnavailable");
        var p = printers.selectOne(PrintSupport.<PrnPrinter>owned(s).eq("credential_ref", ref));
        if (p == null) {
            var at =
                    attempts.selectOne(
                            PrintSupport.<PrnAttempt>owned(s)
                                    .eq("credential_ref", ref)
                                    .isNotNull("printer_no")
                                    .last("LIMIT 1"));
            require(at != null, "print.credentialUnavailable");
            p = printers.selectOne(PrintSupport.<PrnPrinter>owned(s).eq("printer_no", at.getPrinterNo()));
        }
        require(p != null && !"RETIRED".equals(p.getStatus()), "print.credentialUnavailable");
        return vault.open(p.getId(), ref);
    }
}
