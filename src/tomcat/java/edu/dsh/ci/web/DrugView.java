package edu.dsh.ci.web;

import java.util.ArrayList;
import java.util.List;

/**
 * 药品资料视图 JavaBean：承载资料卡 + 该药的条件禁忌条目列表。
 * 对应课堂知识：JSP 和 JavaBean、EL 表达式、JSTL 遍历。
 */
public class DrugView {

    private String name;
    private String aliases;
    private String category;
    private String form;
    private String otcHint;
    private String source;          // 数据来源原文
    private String sourceBasis;     // 展示用语料来源
    private String sourceClass;     // real / gold / demo，决定标签颜色
    private String disclaimer;      // 教学示例的免责声明（可为空）
    private String profileSource;
    private boolean candidate;
    private List<String> titleDrugs = List.of();
    private List<String> warnings = List.of();
    private List<EntryView> entries = new ArrayList<>();
    private List<String> highlightedLines = new ArrayList<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getAliases() { return aliases; }
    public void setAliases(String aliases) { this.aliases = aliases; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getForm() { return form; }
    public void setForm(String form) { this.form = form; }

    public String getOtcHint() { return otcHint; }
    public void setOtcHint(String otcHint) { this.otcHint = otcHint; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getSourceBasis() { return sourceBasis; }
    public void setSourceBasis(String sourceBasis) { this.sourceBasis = sourceBasis; }

    public String getSourceClass() { return sourceClass; }
    public void setSourceClass(String sourceClass) { this.sourceClass = sourceClass; }

    public String getDisclaimer() { return disclaimer; }
    public void setDisclaimer(String disclaimer) { this.disclaimer = disclaimer; }

    public String getProfileSource() { return profileSource; }
    public void setProfileSource(String profileSource) { this.profileSource = profileSource; }

    public boolean isCandidate() { return candidate; }
    public void setCandidate(boolean candidate) { this.candidate = candidate; }

    public List<String> getTitleDrugs() { return titleDrugs; }
    public void setTitleDrugs(List<String> titleDrugs) { this.titleDrugs = titleDrugs; }

    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }

    public List<EntryView> getEntries() { return entries; }
    public void setEntries(List<EntryView> entries) { this.entries = entries; }

    public List<String> getHighlightedLines() { return highlightedLines; }
    public void setHighlightedLines(List<String> highlightedLines) { this.highlightedLines = highlightedLines; }
}
