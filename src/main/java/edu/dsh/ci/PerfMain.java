package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 性能基准：为需求分析报告提供**实测**性能指标，而不是估算值。
 *
 * <p>测量项：词典加载耗时、单句抽取平均耗时、抽取吞吐、全量评测耗时、堆内存占用、示例文档吞吐。
 */
public final class PerfMain {

    public static void main(String[] args) throws IOException, InterruptedException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        StringBuilder sb = new StringBuilder();
        sb.append("条件禁忌抽取 —— 性能基准（实测）\n");
        sb.append("==================================================\n");
        sb.append("JVM: ").append(System.getProperty("java.vm.name")).append(' ')
          .append(System.getProperty("java.version")).append('\n');
        sb.append("OS : ").append(System.getProperty("os.name")).append(' ')
          .append(System.getProperty("os.arch")).append('\n');
        sb.append("CPU: ").append(Runtime.getRuntime().availableProcessors()).append(" 逻辑核\n\n");

        // ---------- 1. 词典加载 ----------
        long t0 = System.nanoTime();
        Extractor ex = new Extractor(root.resolve("data/lexicon"));
        long t1 = System.nanoTime();
        double loadMs = (t1 - t0) / 1e6;
        sb.append(String.format("① 词典加载（6 个词典文件 / 226 条术语）: %.1f ms%n", loadMs));

        List<EvalMain.Case> cases = EvalMain.readGold(root.resolve("data/gold.txt"));
        int sent = cases.size();

        // ---------- 2. 预热 ----------
        for (int i = 0; i < 20; i++) {
            for (EvalMain.Case c : cases) {
                ex.extract(c.sentence(), c.docDrug(), Model.Config.FULL);
            }
        }

        // ---------- 3. 单句抽取耗时 / 吞吐 ----------
        int rounds = 200;
        long n = 0;
        long t2 = System.nanoTime();
        for (int r = 0; r < rounds; r++) {
            for (EvalMain.Case c : cases) {
                ex.extract(c.sentence(), c.docDrug(), Model.Config.FULL);
                n++;
            }
        }
        long t3 = System.nanoTime();
        double totalMs = (t3 - t2) / 1e6;
        double usPer = (t3 - t2) / 1000.0 / n;
        double perSec = n / ((t3 - t2) / 1e9);
        sb.append(String.format("② 单句抽取平均耗时: %.1f μs/句（%d 句 × %d 轮）%n", usPer, sent, rounds));
        sb.append(String.format("③ 抽取吞吐: %.0f 句/秒（单线程）%n", perSec));

        // ---------- 4. 全量评测耗时 ----------
        long t4 = System.nanoTime();
        EvalMain.evaluate(ex, cases, Model.Config.FULL);
        long t5 = System.nanoTime();
        sb.append(String.format("④ 全量评测（130 句 / 116 条金标准 / 四层指标）: %.1f ms%n", (t5 - t4) / 1e6));

        // ---------- 5. 示例文档吞吐 ----------
        Path demoDir = root.resolve("data/demo");
        List<Path> demos = new ArrayList<>();
        if (Files.isDirectory(demoDir)) {
            try (var s = Files.list(demoDir)) {
                s.filter(p -> p.toString().endsWith(".txt")).sorted().forEach(demos::add);
            }
        }
        int docChars = 0;
        int docEntries = 0;
        long t6 = System.nanoTime();
        for (int r = 0; r < 500; r++) {
            for (Path p : demos) {
                String raw = Files.readString(p, StandardCharsets.UTF_8);
                if (r == 0) docChars += raw.length();
                List<Model.Entry> es = ex.extractDocument(raw, ex.canonicalDrug(Render.docName(raw)),
                        Model.Config.FULL);
                if (r == 0) docEntries += es.size();
            }
        }
        long t7 = System.nanoTime();
        sb.append(String.format("⑤ 示例说明书抽取: %d 份文档 / %d 字 → %d 条条目，平均 %.2f ms/份%n",
                demos.size(), docChars, docEntries, (t7 - t6) / 1e6 / 500 / Math.max(1, demos.size())));

        // ---------- 6. 堆内存 ----------
        System.gc();
        Thread.sleep(300);
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024;
        sb.append(String.format("⑥ 常驻堆占用（词典 + 语料加载后）: 约 %d MB（-Xmx 上限 %d MB）%n",
                usedMb, rt.maxMemory() / 1024 / 1024));

        // ---------- 7. 规模统计 ----------
        sb.append('\n').append("规模统计\n");
        sb.append("--------------------------------------------------\n");
        sb.append(String.format("术语总数（展开别名）: %d 条；等级触发词: %d 条%n",
                ex.lexiconSize(), ex.levelTermCount()));
        sb.append(String.format("金标准语料: %d 句（正 %d / 负 %d），金标准条目 %d 条%n",
                cases.size(),
                cases.stream().filter(c -> !c.entries().isEmpty()).count(),
                cases.stream().filter(c -> c.entries().isEmpty()).count(),
                cases.stream().mapToInt(c -> c.entries().size()).sum()));

        String text = sb.toString();
        System.out.println(text);
        Path out = root.resolve("results");
        Files.createDirectories(out);
        Files.writeString(out.resolve("perf.txt"), text, StandardCharsets.UTF_8);
        System.out.println("已写出 results/perf.txt");
    }
}
