package edu.dsh.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class EvaluationValidationCheck {
    public static void main(String[] args) throws IOException {
        Path original = Path.of(args[0], "data");
        Path root = Files.createDirectory(Path.of(args[0], "evaluation-check"));
        Path lexicon = Files.createDirectories(root.resolve("data/lexicon"));
        try (var files = Files.list(original.resolve("lexicon"))) {
            for (Path file : files.toList()) Files.copy(file, lexicon.resolve(file.getFileName()));
        }
        Path gold = root.resolve("data/gold.txt");
        String negative = "### N01\nS: 本品应避免阳光直射。\n";
        requireFailure(root, gold, "# empty\n", "评测语料为空");
        requireFailure(root, gold, "### P01\nD: 甲药\n", "P01 缺少句子");
        requireFailure(root, gold, negative + negative, "样本编号为空或重复");
        requireFailure(root, gold, "### P01\nS: 儿童慎用\nE: levle=慎用\n", "未知或重复字段：levle");
        requireFailure(root, gold, negative, "正式评测要求同时包含");
        requireFailure(root, gold, "### P01\nS: 儿童慎用\n"
                + "E: drug=甲药|level=慎用|target=儿童|population=儿童|cond=0\n", "条件性与条件槽位不一致");
        if (Files.exists(root.resolve("results"))) throw new AssertionError("无效语料不得发布报告");

        var extractor = new Extractor(lexicon);
        if (!Double.isNaN(new EvalMain.Counter().f1())) throw new AssertionError("空指标应为 N/A");
        Files.writeString(gold, "\uFEFF### P01\nD: 甲药\nS: 孕妇禁用，儿童慎用\n"
                + "E: drug=甲药|level=禁用|target=儿童|population=儿童|cond=1\n"
                + "E: drug=甲药|level=慎用|target=孕妇|population=孕妇|cond=1\n");
        var swapped = EvalMain.evaluate(extractor, EvalMain.readGold(gold), Model.Config.FULL);
        if (swapped.entry().tp != 0 || swapped.entry().fp != 2 || swapped.entry().fn != 2
                || swapped.fields().get("population").f1() != 1.0 || swapped.fields().get("level").f1() != 1.0) {
            throw new AssertionError("交换人群后须在条目级报出配对失败");
        }

        Files.writeString(gold, negative);
        EvalMain.main(new String[]{root.toString(), "--negatives"});
        List<Path> firstRuns;
        try (var paths = Files.list(root.resolve("results"))) { firstRuns = paths.toList(); }
        if (firstRuns.size() != 1) throw new AssertionError("应发布一份有效结果");
        String report = Files.readString(firstRuns.get(0).resolve("eval.txt"));
        if (!report.contains("负例句数：1，误报句数：1，误报率：1.0000") || report.contains("F1=")) {
            throw new AssertionError("全负专项只报告负例和误报指标");
        }
        requireFailure(root, gold, "", "评测语料为空");
        if (!Files.readString(firstRuns.get(0).resolve("eval.txt")).equals(report)) {
            throw new AssertionError("失败的评测不能覆盖旧结果");
        }
        Files.writeString(gold, negative);
        EvalMain.main(new String[]{root.toString(), "--negatives"});
        try (var paths = Files.list(root.resolve("results"))) {
            if (paths.count() != 2) throw new AssertionError("重复评测需要独立目录");
        }
    }

    private static void requireFailure(Path root, Path gold, String contents, String reason) throws IOException {
        Files.writeString(gold, contents);
        try {
            EvalMain.main(new String[]{root.toString()});
        } catch (IOException e) {
            if (e.getMessage().contains("gold.txt") && e.getMessage().contains(reason)) return;
            throw new AssertionError("评测报错不符", e);
        }
        throw new AssertionError("应拒绝该语料，原因：" + reason);
    }
}
