package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 演示程序：对示例说明书做结构化抽取，输出「卡片 + 原文高亮」。 */
public final class DemoMain {

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        Extractor ex = new Extractor(root.resolve("data/lexicon"));

        Path dir = root.resolve("data/demo");
        List<Path> files = new ArrayList<>();
        try (var s = Files.list(dir)) {
            s.filter(p -> p.toString().endsWith(".txt")).sorted().forEach(files::add);
        }

        StringBuilder md = new StringBuilder();
        md.append("# 条件禁忌结构化抽取 —— 演示输出\n\n");
        md.append("> 高亮约定：`« »` = 等级触发词，`⟦ ⟧` = 条件槽位\n\n");

        int total = 0;
        int nAbs = 0;
        int nCond = 0;
        Map<String, Integer> slotDist = new LinkedHashMap<>();
        slotDist.put("人群", 0);
        slotDist.put("疾病", 0);
        slotDist.put("时段", 0);
        slotDist.put("合并用药", 0);

        for (Path f : files) {
            String raw = Files.readString(f, StandardCharsets.UTF_8);
            String docName = ex.canonicalDrug(Render.docName(raw));
            List<Model.Entry> entries = ex.extractDocument(raw, docName, Model.Config.FULL);

            md.append("## 文档：").append(f.getFileName()).append("\n\n");
            md.append("**文档主体药品（用于句中未点名时回退）：** ")
              .append(docName == null ? "(未识别)" : docName).append("\n\n");
            md.append("**原文：**\n\n```text\n").append(raw.strip()).append("\n```\n\n");

            md.append("### 结构化条目（共 ").append(entries.size()).append(" 条）\n\n");
            md.append("| # | 药品 | 等级 | 对象 | 人群 | 疾病 | 时段 | 合并用药 | 条件性 |\n");
            md.append("|---|------|------|------|------|------|------|----------|--------|\n");
            int i = 1;
            for (Model.Entry e : entries) {
                md.append("| ").append(i++).append(" | ").append(e.drug()).append(" | ").append(e.level())
                  .append(" | ").append(e.target())
                  .append(" | ").append(join(e.population()))
                  .append(" | ").append(join(e.disease()))
                  .append(" | ").append(join(e.period()))
                  .append(" | ").append(join(e.comedication()))
                  .append(" | ").append(e.conditional() ? "条件禁忌" : "**无条件（绝对）禁忌**")
                  .append(" |\n");
            }
            md.append('\n');

            md.append("### 原文高亮（按句）\n\n```text\n");
            for (String s : Norm.sentences(raw)) {
                md.append(Render.markMerged(s, entries, "«", "»", "⟦", "⟧")).append("\n");
            }
            md.append("```\n\n");

            md.append("### 逐条结构化卡片\n\n");
            i = 1;
            for (Model.Entry e : entries) {
                total++;
                if (e.conditional()) nCond++;
                else nAbs++;
                if (!e.population().isEmpty()) slotDist.merge("人群", 1, Integer::sum);
                if (!e.disease().isEmpty()) slotDist.merge("疾病", 1, Integer::sum);
                if (!e.period().isEmpty()) slotDist.merge("时段", 1, Integer::sum);
                if (!e.comedication().isEmpty()) slotDist.merge("合并用药", 1, Integer::sum);

                md.append("**卡片 ").append(i++).append("**\n\n");
                md.append("- 药品：`").append(e.drug()).append("`\n");
                md.append("- 等级：**").append(e.level()).append("**\n");
                md.append("- 对象：`").append(e.target()).append("`\n");
                md.append("- 条件槽位：");
                List<String> parts = new ArrayList<>();
                if (!e.population().isEmpty()) parts.add("人群=" + join(e.population()));
                if (!e.disease().isEmpty()) parts.add("疾病=" + join(e.disease()));
                if (!e.period().isEmpty()) parts.add("时段=" + join(e.period()));
                if (!e.comedication().isEmpty()) parts.add("合并用药=" + join(e.comedication()));
                md.append(parts.isEmpty() ? "**（无）→ 判为无条件（绝对）禁忌**" : String.join("；", parts));
                md.append('\n');
                md.append("- 判定：").append(e.conditional() ? "条件禁忌" : "无条件（绝对）禁忌").append('\n');
                md.append("- 证据原文：`")
                  .append(Render.mark(e.sentence(), e.spans(), "«", "»", "⟦", "⟧")).append("`\n");
                md.append("- 完整句：").append(e.sentence()).append('\n');
                md.append('\n');
            }
        }

        md.append("## 演示统计\n\n");
        md.append("- 抽取条目总数：").append(total).append('\n');
        md.append("- 条件禁忌：").append(nCond).append(" 条\n");
        md.append("- 无条件（绝对）禁忌：").append(nAbs).append(" 条\n");
        md.append("- 槽位命中分布：");
        List<String> sd = new ArrayList<>();
        slotDist.forEach((k, v) -> sd.add(k + " " + v + " 条"));
        md.append(String.join("；", sd)).append('\n');

        String text = md.toString();
        Path out = root.resolve("results");
        Files.createDirectories(out);
        Files.writeString(out.resolve("demo.md"), text, StandardCharsets.UTF_8);
        System.out.println("已写出 results/demo.md（条目 " + total + " 条）");
    }

    private static String join(List<String> v) {
        return v.isEmpty() ? "" : String.join("+", v);
    }
}
