package edu.dsh.ci.web;

import edu.dsh.ci.AnalysisService;
import edu.dsh.ci.DrugInfo;
import edu.dsh.ci.Extractor;
import edu.dsh.ci.Render;

import java.util.List;

/** 将业务结果转换为 JSP 与 AJAX 共用的 JavaBean。 */
public final class ViewService {
    public record Result(String mode, List<DrugView> drugs) {}

    private final AnalysisService analysis;
    private final DrugInfo pharmacy;

    public ViewService(Extractor extractor, DrugInfo pharmacy) {
        this.analysis = new AnalysisService(extractor, pharmacy);
        this.pharmacy = pharmacy;
    }

    public Result analyze(String text, String drug, String mode) {
        AnalysisService.Result result = analysis.analyze(text, drug, AnalysisService.Mode.fromParameter(mode));
        return new Result(result.mode().code(), result.documents().stream().map(ViewService::toView).toList());
    }

    public boolean isPureDrugName(String text) {
        return analysis.wouldQuery(text);
    }

    public List<DrugView> queryDrugs(String keyword) {
        return analyze(keyword, null, "query").drugs();
    }

    public DrugView extractText(String text) {
        return toView(analysis.extract(text, null));
    }

    private static DrugView toView(AnalysisService.Document document) {
        DrugView view = new DrugView();
        view.setName(document.name().isEmpty() ? "(未识别)" : document.name());
        DrugInfo.Info info = document.profile();
        if (info != null) {
            view.setAliases(info.aliases());
            view.setCategory(info.category());
            view.setForm(info.form());
            view.setOtcHint(info.otcHint());
            view.setSource(info.source());
        }
        AnalysisService.Source evidence = document.evidenceSource();
        view.setSourceBasis(evidence.label());
        view.setSourceClass(evidence.code());
        view.setProfileSource(document.profileSource().code());
        view.setTitleDrugs(document.titleDrugs());
        view.setCandidate(document.candidate());
        view.setWarnings(document.warnings());
        if (evidence == AnalysisService.Source.DEMO) {
            view.setDisclaimer("以上为分类通识示例，仅用于演示抽取算法。");
        } else if (document.sourceText().isBlank() && !document.warnings().isEmpty()) {
            view.setDisclaimer(document.warnings().get(0));
        }
        view.setEntries(document.entries().stream().map(EntryView::new).toList());
        view.setHighlightedLines(document.sentences().stream()
                .map(sentence -> Render.markMerged(sentence.text(), sentence.entries(),
                        "<mark class='lv'>", "</mark>", "<mark class='sl'>", "</mark>"))
                .toList());
        return view;
    }

    public int pharmacySize() {
        return pharmacy.size();
    }
}
