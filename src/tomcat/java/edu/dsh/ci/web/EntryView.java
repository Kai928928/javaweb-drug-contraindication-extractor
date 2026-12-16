package edu.dsh.ci.web;

import edu.dsh.ci.Model;
import edu.dsh.ci.Render;

import java.util.List;

/**
 * 条目视图 JavaBean。
 * 把内核的 Model.Entry（record）包装成标准 JavaBean，便于 JSP 的 EL 表达式 ${e.drug}
 * 与 JSTL 标签直接访问；同时预计算好等级样式类与高亮 HTML。
 *
 * 对应课堂知识：JSP 和 JavaBean、EL 表达式。
 */
public class EntryView {

    private String drug;
    private String level;
    private String levelClass;
    private String target;
    private String population;
    private String disease;
    private String period;
    private String comedication;
    private String conditional;
    private String evidenceHtml;
    private String sentenceHtml;

    public EntryView() {
    }

    public EntryView(Model.Entry e) {
        this.drug = e.drug();
        this.level = e.level();
        this.levelClass = "禁用".equals(level) ? "lv-jin"
                : ("忌用".equals(level) ? "lv-ji" : "lv-shen");
        this.target = e.target();
        this.population = join(e.population());
        this.disease = join(e.disease());
        this.period = join(e.period());
        this.comedication = join(e.comedication());
        this.conditional = e.conditional() ? "条件禁忌" : "无条件(绝对)";
        this.evidenceHtml = Render.mark(e.sentence(), e.spans(),
                "<mark class='lv'>", "</mark>", "<mark class='sl'>", "</mark>");
    }

    private static String join(List<String> v) {
        return v == null || v.isEmpty() ? "" : String.join("+", v);
    }

    public String getDrug() { return drug; }
    public void setDrug(String drug) { this.drug = drug; }

    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }

    public String getLevelClass() { return levelClass; }
    public void setLevelClass(String levelClass) { this.levelClass = levelClass; }

    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }

    public String getPopulation() { return population; }
    public void setPopulation(String population) { this.population = population; }

    public String getDisease() { return disease; }
    public void setDisease(String disease) { this.disease = disease; }

    public String getPeriod() { return period; }
    public void setPeriod(String period) { this.period = period; }

    public String getComedication() { return comedication; }
    public void setComedication(String comedication) { this.comedication = comedication; }

    public String getConditional() { return conditional; }
    public void setConditional(String conditional) { this.conditional = conditional; }

    public String getEvidenceHtml() { return evidenceHtml; }
    public void setEvidenceHtml(String evidenceHtml) { this.evidenceHtml = evidenceHtml; }

    public String getSentenceHtml() { return sentenceHtml; }
    public void setSentenceHtml(String sentenceHtml) { this.sentenceHtml = sentenceHtml; }

    /** 供 JSP 里一行显示所有条件槽位（避免脚本片段）。 */
    public String getSlotsText() {
        StringBuilder sb = new StringBuilder();
        if (!population.isEmpty()) sb.append("人群=").append(population).append("；");
        if (!disease.isEmpty()) sb.append("疾病=").append(disease).append("；");
        if (!period.isEmpty()) sb.append("时段=").append(period).append("；");
        if (!comedication.isEmpty()) sb.append("合并用药=").append(comedication).append("；");
        if (sb.length() == 0) return "（无）→ 无条件（绝对）禁忌";
        return sb.substring(0, sb.length() - 1);
    }
}
