package ai.neargo.shop.print.api;

import java.math.*;
import java.time.*;
import java.util.*;

/** 模板选择；PINNED_VERSION 时 templateNo ＋ templateVersion 指定一版（每行一版，版本＝编号＋序号）。 */
public record TemplateSelection(
        TemplateSelectionMode mode, String variantCode, String templateNo, Integer templateVersion) {}
