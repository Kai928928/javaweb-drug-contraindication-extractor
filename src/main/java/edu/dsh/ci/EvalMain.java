package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评测主程序：在自建金标准语料上计算多层级指标，并做消融实验。
 *
 * <p>指标口径（全部为微平均 micro）：
 * <ul>
 *   <li>触发识别：句级二分类（该句是否含禁忌表述）</li>
 *   <li>等级分类 / 各条件槽位 / 对象 / 条件性：句内字段值多重集合比较</li>
 *   <li>条目级精确匹配：完整元组集合比较（含对象字段）</li>
 *   <li>条目级（不含对象）：对象的派生字段，单独观察以避免循环论证</li>
 * </ul>
 */
public final class EvalMain {

    record Case(String id, String docDrug, String sentence, List<Map<String, String>> entries) {}

    static final class Counter {
        int tp;
        int fp;
        int fn;

        void add(int t, int f, int n) {
            tp += t;
            fp += f;
            fn += n;
        }

        double p() {
            return tp + fp == 0 ? 1.0 : (double) tp / (tp + fp);
        }

        double r() {
            return tp + fn == 0 ? 1.0 : (double) tp / (tp + fn);
        }

        double f1() {
            double p = p();
            double r = r();
            return p + r == 0 ? 0.0 : 2 * p * r / (p + r);
        }

        String line() {
            return String.format("P=%.4f  R=%.4f  F1=%.4f   (TP=%d FP=%d FN=%d)", p(), r(), f1(), tp, fp, fn);
        }
    }

    private static final String[] FIELDS =
            {"drug", "level", "population", "disease", "period", "comed", "target", "cond"};

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        Extractor ex = new Extractor(root.resolve("data/lexicon"));
        List<Case> cases = readGold(root.resolve("data/gold.txt"));

        int posSent = 0;
        int negSent = 0;
        int entries = 0;
        for (Case c : cases) {
            if (c.entries().isEmpty()) negSent++;
            else posSent++;
            entries += c.entries().size();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("条件禁忌结构化抽取 —— 评测报告\n");
        sb.append("==================================================\n");
        String fixtureVersion = System.getProperty("ci.fixtureVersion", "");
        if (!fixtureVersion.isBlank()) {
            sb.append("数据来源：教学数据 ").append(fixtureVersion).append('\n');
        }
        sb.append(String.format("语料：%d 句（正样本 %d 句 / 负样本 %d 句），金标准条目 %d 条%n",
                cases.size(), posSent, negSent, entries));
        sb.append(String.format("词典规模：术语 %d 条，等级触发词 %d 条%n", ex.lexiconSize(), ex.levelTermCount()));
        sb.append('\n');

        // ---------- 消融实验 ----------
        Map<String, Model.Config> runs = new LinkedHashMap<>();
        runs.put("完整模型", Model.Config.FULL);
        runs.put("消融A：去结构模式", Model.Config.FULL.withoutPatterns());
        runs.put("消融B：去术语词典", Model.Config.FULL.withoutLexicon());
        runs.put("消融C：去文档主体回退", new Model.Config(true, true, false));

        Map<String, Counter> entryByRun = new LinkedHashMap<>();
        sb.append("一、消融实验（条目级精确匹配 F1）\n");
        sb.append("--------------------------------------------------\n");
        for (Map.Entry<String, Model.Config> r : runs.entrySet()) {
            RunResult rr = evaluate(ex, cases, r.getValue());
            entryByRun.put(r.getKey(), rr.entry());
            sb.append(String.format("%-22s %s%n", r.getKey(), rr.entry().line()));
        }
        sb.append('\n');

        // ---------- 完整模型分层指标 ----------
        RunResult full = evaluate(ex, cases, Model.Config.FULL);
        sb.append("二、完整模型分层指标\n");
        sb.append("--------------------------------------------------\n");
        sb.append(String.format("%-24s %s%n", "① 触发识别（句级）", full.trigger().line()));
        sb.append(String.format("%-24s %s%n", "② 条目级（含对象）", full.entry().line()));
        sb.append(String.format("%-24s %s%n", "③ 条目级（不含对象）", full.entryNoTarget().line()));
        for (String f : FIELDS) {
            sb.append(String.format("%-24s %s%n", "④ 字段·" + cn(f), full.fields().get(f).line()));
        }
        sb.append('\n');

        // ---------- 混淆与错误分析 ----------
        sb.append("三、错误分析（完整模型，条目级不一致的样本）\n");
        sb.append("--------------------------------------------------\n");
        int shown = 0;
        for (Case c : cases) {
            List<Model.Entry> pred = ex.extract(c.sentence(), c.docDrug(), Model.Config.FULL);
            Set2 g = keySet(goldKeys(c));
            Set2 p = keySet(predKeys(pred));
            if (g.equals(p)) continue;
            shown++;
            sb.append(String.format("[%s] %s%n", c.id(), c.sentence()));
            sb.append(String.format("   金标准：%s%n", g.isEmpty() ? "(空)" : String.join(" ; ", g.sorted())));
            sb.append(String.format("   系统  ：%s%n", p.isEmpty() ? "(空)" : String.join(" ; ", p.sorted())));
        }
        if (shown == 0) sb.append("无差异样本。\n");
        sb.append('\n');

        // ---------- 字段级明细表（供报告引用） ----------
        sb.append("四、字段级明细（完整模型）\n");
        sb.append("--------------------------------------------------\n");
        sb.append(String.format("%-12s %8s %8s %8s %6s %6s %6s%n", "字段", "P", "R", "F1", "TP", "FP", "FN"));
        for (String f : FIELDS) {
            Counter c = full.fields().get(f);
            sb.append(String.format("%-12s %8.4f %8.4f %8.4f %6d %6d %6d%n",
                    cn(f), c.p(), c.r(), c.f1(), c.tp, c.fp, c.fn));
        }

        String text = sb.toString();
        System.out.println(text);
        Path out = root.resolve("results");
        Files.createDirectories(out);
        Files.writeString(out.resolve("eval.txt"), text, StandardCharsets.UTF_8);

        StringBuilder csv = new StringBuilder("run,metric,P,R,F1,TP,FP,FN\n");
        for (Map.Entry<String, Counter> e : entryByRun.entrySet()) {
            csv.append(String.format("%s,entry,%f,%f,%f,%d,%d,%d%n", e.getKey(),
                    e.getValue().p(), e.getValue().r(), e.getValue().f1(),
                    e.getValue().tp, e.getValue().fp, e.getValue().fn));
        }
        csv.append(String.format("完整模型,trigger,%f,%f,%f,%d,%d,%d%n", full.trigger().p(), full.trigger().r(),
                full.trigger().f1(), full.trigger().tp, full.trigger().fp, full.trigger().fn));
        for (String f : FIELDS) {
            Counter c = full.fields().get(f);
            csv.append(String.format("完整模型,%s,%f,%f,%f,%d,%d,%d%n", cn(f), c.p(), c.r(), c.f1(), c.tp, c.fp, c.fn));
        }
        Files.writeString(out.resolve("eval.csv"), csv.toString(), StandardCharsets.UTF_8);
        System.out.println("已写出 results/eval.txt 与 results/eval.csv");
    }

    record RunResult(Counter trigger, Counter entry, Counter entryNoTarget, Map<String, Counter> fields) {}

    static RunResult evaluate(Extractor ex, List<Case> cases, Model.Config cfg) {
        Counter trigger = new Counter();
        Counter entry = new Counter();
        Counter entryNoTarget = new Counter();
        Map<String, Counter> fields = new LinkedHashMap<>();
        for (String f : FIELDS) fields.put(f, new Counter());

        for (Case c : cases) {
            List<Model.Entry> pred = ex.extract(c.sentence(), c.docDrug(), cfg);
            boolean gPos = !c.entries().isEmpty();
            boolean pPos = !pred.isEmpty();
            trigger.add(gPos && pPos ? 1 : 0, !gPos && pPos ? 1 : 0, gPos && !pPos ? 1 : 0);

            msAdd(entry, goldKeys(c), predKeys(pred));
            msAdd(entryNoTarget, goldKeysNoTarget(c), predKeysNoTarget(pred));
            for (String f : FIELDS) {
                List<String> gv = new ArrayList<>();
                for (Map<String, String> e : c.entries()) gv.addAll(goldVals(e, f));
                List<String> pv = new ArrayList<>();
                for (Model.Entry e : pred) pv.addAll(predVals(e, f));
                msAdd(fields.get(f), gv, pv);
            }
        }
        return new RunResult(trigger, entry, entryNoTarget, fields);
    }

    /** 多重集合比较并累加 TP/FP/FN。 */
    static void msAdd(Counter c, List<String> gold, List<String> pred) {
        Map<String, Integer> g = count(gold);
        Map<String, Integer> p = count(pred);
        int tp = 0;
        int fp = 0;
        int fn = 0;
        for (Map.Entry<String, Integer> e : p.entrySet()) {
            int gv = g.getOrDefault(e.getKey(), 0);
            tp += Math.min(gv, e.getValue());
            fp += Math.max(0, e.getValue() - gv);
        }
        for (Map.Entry<String, Integer> e : g.entrySet()) {
            int pv = p.getOrDefault(e.getKey(), 0);
            fn += Math.max(0, e.getValue() - pv);
        }
        c.add(tp, fp, fn);
    }

    static Map<String, Integer> count(List<String> in) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String s : in) m.merge(s, 1, Integer::sum);
        return m;
    }

    static List<String> goldVals(Map<String, String> e, String field) {
        String v = e.getOrDefault(field, "");
        if (v == null || v.isEmpty()) return List.of();
        return List.of(v.split("\\+"));
    }

    static List<String> predVals(Model.Entry e, String field) {
        return switch (field) {
            case "drug" -> List.of(e.drug());
            case "level" -> List.of(e.level());
            case "target" -> List.of(e.target());
            case "cond" -> List.of(e.conditional() ? "1" : "0");
            case "population" -> e.population();
            case "disease" -> e.disease();
            case "period" -> e.period();
            case "comed" -> e.comedication();
            default -> List.of();
        };
    }

    static String goldKey(Map<String, String> e) {
        return String.join("\u0001", nz(e.get("drug")), nz(e.get("level")), nz(e.get("population")),
                nz(e.get("disease")), nz(e.get("period")), nz(e.get("comed")),
                "1".equals(e.get("cond")) ? "条件" : "无条件", nz(e.get("target")));
    }

    static String goldKeyNoTarget(Map<String, String> e) {
        return String.join("\u0001", nz(e.get("drug")), nz(e.get("level")), nz(e.get("population")),
                nz(e.get("disease")), nz(e.get("period")), nz(e.get("comed")),
                "1".equals(e.get("cond")) ? "条件" : "无条件");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static List<String> goldKeys(Case c) {
        List<String> out = new ArrayList<>();
        for (Map<String, String> e : c.entries()) out.add(goldKey(e));
        return out;
    }

    static List<String> goldKeysNoTarget(Case c) {
        List<String> out = new ArrayList<>();
        for (Map<String, String> e : c.entries()) out.add(goldKeyNoTarget(e));
        return out;
    }

    static List<String> predKeys(List<Model.Entry> pred) {
        List<String> out = new ArrayList<>();
        for (Model.Entry e : pred) out.add(e.key());
        return out;
    }

    static List<String> predKeysNoTarget(List<Model.Entry> pred) {
        List<String> out = new ArrayList<>();
        for (Model.Entry e : pred) out.add(e.keyWithoutTarget());
        return out;
    }

    static Set2 keySet(List<String> in) {
        return new Set2(in);
    }

    /** 便于打印的可排序字符串集合（保留多重性语义的简化版）。 */
    static final class Set2 {
        private final List<String> items;

        Set2(List<String> in) {
            this.items = new ArrayList<>(in);
        }

        List<String> sorted() {
            List<String> l = new ArrayList<>(items);
            l.sort(String::compareTo);
            return l;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Set2 s && count(items).equals(count(s.items));
        }

        @Override
        public int hashCode() {
            return count(items).hashCode();
        }

        boolean isEmpty() {
            return items.isEmpty();
        }
    }

    static List<Case> readGold(Path p) throws IOException {
        List<Case> out = new ArrayList<>();
        String id = null;
        String doc = null;
        String sentence = null;
        List<Map<String, String>> entries = new ArrayList<>();
        for (String raw : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (line.startsWith("###")) {
                if (id != null && sentence != null) out.add(new Case(id, doc, sentence, entries));
                id = line.substring(3).strip();
                doc = null;
                sentence = null;
                entries = new ArrayList<>();
                continue;
            }
            if (line.startsWith("#")) continue;
            if (line.startsWith("S:")) {
                sentence = line.substring(2).strip();
            } else if (line.startsWith("D:")) {
                doc = line.substring(2).strip();
            } else if (line.startsWith("E:")) {
                Map<String, String> m = new LinkedHashMap<>();
                for (String kv : line.substring(2).strip().split("\\|")) {
                    int i = kv.indexOf('=');
                    if (i > 0) m.put(kv.substring(0, i).strip(), kv.substring(i + 1).strip());
                }
                entries.add(m);
            }
        }
        if (id != null && sentence != null) out.add(new Case(id, doc, sentence, entries));
        return out;
    }

    static String cn(String f) {
        return switch (f) {
            case "drug" -> "药品";
            case "level" -> "等级";
            case "population" -> "人群";
            case "disease" -> "疾病";
            case "period" -> "时段";
            case "comed" -> "合并用药";
            case "target" -> "对象";
            case "cond" -> "条件性";
            default -> f;
        };
    }
}
