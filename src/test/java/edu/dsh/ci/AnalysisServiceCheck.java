package edu.dsh.ci;

import edu.dsh.ci.web.EntryView;
import edu.dsh.ci.web.ViewService;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class AnalysisServiceCheck {
    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[0], "data");
        Extractor extractor = new Extractor(data.resolve("lexicon"));
        DrugInfo pharmacy = DrugInfo.load(data.resolve("pharmacy/drug_info.tsv"));
        AtomicInteger calls = new AtomicInteger();
        var analysis = new AnalysisService(extractor, pharmacy, (sentence, subject) -> {
            calls.incrementAndGet();
            return extractor.extract(sentence, subject, Model.Config.FULL);
        });
        var web = new ViewService(extractor, pharmacy);

        String text = " \r\n甲药慎用。儿童禁用。 ";
        var inferred = analysis.extract(text, null);
        check(inferred.sourceText().equals(text), "保留提交文本");
        check(inferred.subject().isEmpty() && inferred.name().equals("甲药"), "资料显示药名与缺省主体分离");
        check(drugs(inferred).equals(List.of("甲药", "未指明药品")), "后句不能借用前句明确药品");
        check(inferred.evidenceSource() == AnalysisService.Source.INPUT
                && inferred.profileSource() == AnalysisService.Source.DEMO, "输入证据与资料来源分开");
        inferred.entries();
        inferred.entries();
        check(calls.get() == 2, "两个句子各分析一次");
        var view = web.analyze(text, null, "extract").drugs().get(0);
        check(view.getEntries().stream().map(EntryView::getDrug).toList().equals(drugs(inferred)),
                "Web 视图和业务结果一致");
        check(view.getSourceClass().equals("input") && view.getProfileSource().equals("demo"),
                "视图来源独立");
        check(view.getHighlightedLines().size() == 2 && view.getHighlightedLines().get(1).contains("儿童"),
                "高亮与条目使用同一句证据");

        var explicit = analysis.extract(text, "甲片");
        check(drugs(explicit).equals(List.of("甲药", "甲药")), "显式别名归一");
        var partial = analysis.extract("儿童慎用", "甲");
        check(drugs(partial).equals(List.of("甲")) && partial.profile() == null, "模糊候选不补充资料或主体");
        var absent = analysis.extract("儿童慎用", "丙药");
        check(drugs(absent).equals(List.of("丙药")) && absent.profile() == null, "无资料仍可分析");
        check(drugs(analysis.extract("与乙药合用慎用。", "甲药")).equals(List.of("甲药")), "合用对象不能成为主体");

        String multi = "【药品名称】通用名称：甲药。儿童慎用。【药品名称】通用名称：乙药。儿童禁用。";
        var titled = analysis.extract(multi, null);
        check(drugs(titled).equals(List.of("甲药", "乙药"))
                && titled.titleDrugs().equals(List.of("甲药", "乙药")) && titled.profile() == null,
                "章节按各自标题归属");
        var conflict = analysis.extract("通用名称：乙药。\n儿童慎用。乙药禁用。", "甲药");
        check(drugs(conflict).equals(List.of("甲药", "乙药"))
                && conflict.subject().equals("甲药") && conflict.titleDrugs().equals(List.of("乙药"))
                && conflict.warnings().size() == 1, "保留冲突标题、手填主体和句内明确药名");

        var query = analysis.analyze("甲片", null, AnalysisService.Mode.AUTO);
        check(query.mode() == AnalysisService.Mode.QUERY && !query.documents().get(0).candidate()
                && query.documents().get(0).evidenceSource() == AnalysisService.Source.DEMO, "自动别名查询");
        check(analysis.analyze("甲片", null, AnalysisService.Mode.EXTRACT).mode() == AnalysisService.Mode.EXTRACT,
                "显式模式优先");
        var candidates = analysis.analyze("示例分类", null, AnalysisService.Mode.QUERY).documents();
        check(candidates.size() == 2 && candidates.stream().allMatch(AnalysisService.Document::candidate),
                "分类查询只提供候选");
        check(candidates.get(1).entries().isEmpty() && !candidates.get(1).warnings().isEmpty()
                && candidates.get(1).evidenceSource() == AnalysisService.Source.UNKNOWN, "资料无语料时显示提示");
        check(analysis.analyze("找不到的名称", null, AnalysisService.Mode.QUERY).documents().isEmpty(),
                "手动查询无结果");
        check(analysis.analyze(" ", null, AnalysisService.Mode.QUERY).mode() == AnalysisService.Mode.EMPTY, "空输入兼容");
    }

    private static List<String> drugs(AnalysisService.Document result) {
        return result.entries().stream().map(Model.Entry::drug).toList();
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
