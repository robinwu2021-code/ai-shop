package ai.neargo.shop.printing.service;

import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintDocument;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** Adapts frozen rich output into the canonical task without replacing the legacy document contract. */
public final class PreparedPrintJobs {
    private PreparedPrintJobs() {}
    public static void initialize(PrnJob job) {
        job.setDeviceNo(job.getPrinterNo());
        job.setPartNo(job.getDocumentKey() == null ? job.getJobNo() : job.getDocumentKey().substring(0, Math.min(32,job.getDocumentKey().length())));
        job.setTemplateNo(job.getTemplateVersionNo()==null ? "BUILTIN" : job.getTemplateVersionNo());
        job.setRequestedBy(job.getCreatedBy()==null ? "PRINT_CENTER" : job.getCreatedBy());
        job.setAttemptCount(0);
        job.setOriginalJobNo(job.getParentJobNo());
        // Read the frozen layout, never recompile or paginate historical documents.
        var json = new ObjectMapper();
        var layout = json.readValue(job.getLayoutSnapshot(), ai.neargo.shop.print.api.PrintLayout.class);
        var lines = new java.util.ArrayList<String>();
        var rendered = new StringBuilder();
        for (var page : layout.pages()) for (var drawing : page.drawings()) {
            if (drawing instanceof ai.neargo.shop.print.api.PrintDrawing.TextRun text) {
                lines.add(text.text());
                rendered.append(text.text()).append('\n');
            }
        }
        // 交给打印端口的纯文本文档（设计列 document_snapshot）；执行端用冻结的排版，不读它
        job.setDocumentSnapshot(json.writeValueAsString(java.util.Map.of(
                "scene", job.getScene(), "jobNo", job.getJobNo(), "lines", lines)));
        job.setRenderedContent(rendered.toString());
    }
}
