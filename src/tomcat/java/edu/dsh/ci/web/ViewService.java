package edu.dsh.ci.web;

import edu.dsh.ci.DrugInfo;
import edu.dsh.ci.Extractor;
import edu.dsh.ci.Model;
import edu.dsh.ci.Norm;
import edu.dsh.ci.Render;

import java.util.ArrayList;
import java.util.List;

/**
 * 视图服务：把内核的抽取结果 / 资料库信息构造成JSP需要的JavaBean。
 * 它是控制器（Servlet）与模型（内核）之间的桥梁，属于 MVC 中的 Service 层。
 */
public final class ViewService {

    private final Extractor extractor;
    private final DrugInfo pharmacy;

    public ViewService(Extractor extractor, DrugInfo pharmacy) {
        this.extractor = extractor;
        this.pharmacy = pharmacy;
    }

    /** 判断输入是否为「纯药名」（短、无句读标点、资料库可命中）。 */
    public boolean isPureDrugName(String text) {
        if (text == null || text.isBlank()) return false;
        String t = text.strip();
        if (t.length() > 24) return false;
        if (t.matches(".*[。！？；;，,、\\n].*")) return false;
        return !pharmacy.search(t, 1).isEmpty();
    }

    /** 资料库查询 -> 药品资料Bean列表（以条件禁忌为核心）。 */
    public List<DrugView> queryDrugs(String keyword) {
        List<DrugView> out = new ArrayList<>();
        for (DrugInfo.Info d : pharmacy.search(keyword, 20)) {
            out.add(buildDrugView(d, d.realContra(), d.name(), true));
        }
        return out;
    }

    /**
     * 说明书文本抽取 -> 识别药品并抽取，同时带出该药资料。
     * 返回 null 表示未识别到药品（只有抽取结果，无资料卡）。
     */
    public DrugView extractText(String text) {
        String doc = Render.docName(text);
        String canon = extractor.canonicalDrug(doc);
        List<Model.Entry> entries = extractor.extractDocument(text, canon, Model.Config.FULL);
        if ((canon == null || canon.isBlank()) && !entries.isEmpty()) {
            String fromEntry = entries.get(0).drug();
            if (fromEntry != null && !fromEntry.isBlank() && !fromEntry.equals("未指明药品")) {
                canon = extractor.canonicalDrug(fromEntry);
            }
        }
        DrugView view = null;
        if (canon != null && !canon.isBlank()) {
            DrugInfo.Info info = pharmacy.get(canon);
            if (info == null) {
                List<DrugInfo.Info> hit = pharmacy.search(canon, 1);
                if (!hit.isEmpty()) info = hit.get(0);
            }
            if (info != null) view = buildDrugView(info, text, canon, false);
        }
        if (view == null) {
            view = new DrugView();
            view.setName(canon == null || canon.isBlank() ? "(未识别)" : canon);
            view.setEntries(toEntryViews(entries));
        }
        // 整段文本的高亮行（供"原文高亮"区显示）
        List<String> lines = new ArrayList<>();
        for (String s : Norm.sentences(text)) {
            lines.add(Render.markMerged(s, entries,
                    "<mark class='lv'>", "</mark>", "<mark class='sl'>", "</mark>"));
        }
        view.setHighlightedLines(lines);
        return view;
    }

    /** 由资料 + 语料构造药品资料Bean，并现场跑抽取引擎。 */
    private DrugView buildDrugView(DrugInfo.Info d, String corpus, String drugName, boolean fromDb) {
        DrugView v = new DrugView();
        v.setName(d.name());
        v.setAliases(d.aliases());
        v.setCategory(d.category());
        v.setForm(d.form());
        v.setOtcHint(d.otcHint());
        v.setSource(d.source());

        String src = d.source();
        if (src.isBlank()) {
            v.setSourceBasis("来源待核"); v.setSourceClass("unknown");
        } else if (src.contains("真实说明书语料")) {
            v.setSourceBasis("真实说明书语料"); v.setSourceClass("real");
        } else if (src.contains("自建金标准语料")) {
            v.setSourceBasis("项目自建金标准标注语料"); v.setSourceClass("gold");
        } else {
            v.setSourceBasis("分类通识示例（教学级，非该药说明书原文）"); v.setSourceClass("demo");
            v.setDisclaimer("该药暂无真实说明书语料，上表为按药理分类生成的教材级通识示例，"
                    + "仅用于演示抽取算法，不可用于真实用药决策。");
        }

        List<Model.Entry> entries = extractor.extractDocument(corpus, drugName, Model.Config.FULL);
        v.setEntries(toEntryViews(entries));

        if (fromDb && !corpus.isBlank()) {
            List<String> lines = new ArrayList<>();
            for (String s : Norm.sentences(corpus)) {
                lines.add(Render.markMerged(s, entries,
                        "<mark class='lv'>", "</mark>", "<mark class='sl'>", "</mark>"));
            }
            v.setHighlightedLines(lines);
        }
        return v;
    }

    private List<EntryView> toEntryViews(List<Model.Entry> entries) {
        List<EntryView> out = new ArrayList<>();
        for (Model.Entry e : entries) out.add(new EntryView(e));
        return out;
    }

    public int pharmacySize() {
        return pharmacy.size();
    }
}
