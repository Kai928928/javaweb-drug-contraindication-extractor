package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
            return ratio(tp, tp + fp);
        }

        double r() {
            return ratio(tp, tp + fn);
        }

        double f1() {
            return ratio(2L * tp, 2L * tp + fp + fn);
        }

        String line() {
            return String.format(Locale.ROOT, "P=%s  R=%s  F1=%s   (TP=%d FP=%d FN=%d)",
                    metric(p()), metric(r()), metric(f1()), tp, fp, fn);
        }
    }

    private static double ratio(long numerator, long denominator) {
        return denominator == 0 ? Double.NaN : (double) numerator / denominator;
    }

    private static String metric(double value) {
        return Double.isNaN(value) ? "N/A" : String.format(Locale.ROOT, "%.4f", value);
    }

    private static String csvMetric(double value) {
        return Double.isNaN(value) ? "N/A" : String.format(Locale.ROOT, "%.6f", value);
    }

    private static final String[] FIELDS =
            {"drug", "level", "population", "disease", "period", "comed", "target", "cond"};
    private static final Set<String> GOLD_FIELDS = Set.of(FIELDS);
    private static final List<String> SLOTS = List.of("population", "disease", "period", "comed");

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        boolean negativesOnly = args.length == 2 && "--negatives".equals(args[1]);
        if (args.length > 1 && !negativesOnly) {
            throw new IOException("用法：EvalMain [工程目录] [--negatives]");
        }
        Extractor ex = new Extractor(root.resolve("data/lexicon"));
        Path gold = root.resolve("data/gold.txt");
        List<Case> cases = readGold(gold);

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
        if (negativesOnly) {
            if (posSent > 0) throw new IOException(gold + "：全负专项包含正样本");
            int falsePositiveSentences = evaluate(ex, cases, Model.Config.FULL).trigger().fp;
            String rate = metric(ratio(falsePositiveSentences, negSent));
            sb.append("负例句数：").append(negSent).append("，误报句数：").append(falsePositiveSentences)
                    .append("，误报率：").append(rate).append('\n');
            publish(root, sb.toString(), "negative_sentences,false_positive_sentences,false_positive_rate\n"
                    + negSent + "," + falsePositiveSentences + "," + rate + "\n");
            return;
        }
        if (posSent == 0 || negSent == 0) {
            throw new IOException(gold + "：正式评测要求同时包含正样本和负样本，全负专项请指定 --negatives");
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
            sb.append(String.format(Locale.ROOT, "%-12s %8s %8s %8s %6d %6d %6d%n",
                    cn(f), metric(c.p()), metric(c.r()), metric(c.f1()), c.tp, c.fp, c.fn));
        }

        StringBuilder csv = new StringBuilder("run,metric,P,R,F1,TP,FP,FN\n");
        for (Map.Entry<String, Counter> e : entryByRun.entrySet()) {
            appendMetric(csv, e.getKey(), "entry", e.getValue());
        }
        appendMetric(csv, "完整模型", "trigger", full.trigger());
        for (String f : FIELDS) {
            appendMetric(csv, "完整模型", cn(f), full.fields().get(f));
        }
        publish(root, sb.toString(), csv.toString());
    }

    private static void appendMetric(StringBuilder csv, String run, String name, Counter c) {
        csv.append(String.format(Locale.ROOT, "%s,%s,%s,%s,%s,%d,%d,%d%n",
                run, name, csvMetric(c.p()), csvMetric(c.r()), csvMetric(c.f1()), c.tp, c.fp, c.fn));
    }

    private static void publish(Path root, String report, String csv) throws IOException {
        Path results = Files.createDirectories(root.resolve("results"));
        String run = "eval-" + UUID.randomUUID();
        Path staging = Files.createDirectory(results.resolve("." + run));
        Files.writeString(staging.resolve("eval.txt"), report, StandardCharsets.UTF_8);
        Files.writeString(staging.resolve("eval.csv"), csv, StandardCharsets.UTF_8);
        Path published = results.resolve(run);
        try {
            Files.move(staging, published, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(staging, published);
        }
        System.out.println(report);
        System.out.println("评测结果：" + published);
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
        Set<String> ids = new HashSet<>();
        String id = null;
        String doc = null;
        String sentence = null;
        List<Map<String, String>> entries = new ArrayList<>();
        int lineNumber = 0;
        int caseStart = 0;
        for (String raw : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            String line = DataFile.removeInitialBom(raw, ++lineNumber).strip();
            if (line.isEmpty()) continue;
            if (line.startsWith("###")) {
                if (id != null) out.add(finishCase(p, caseStart, id, doc, sentence, entries));
                id = line.substring(3).strip();
                if (id.isEmpty() || !ids.add(id)) {
                    throw DataFile.invalid(p, lineNumber, "样本编号为空或重复：" + id);
                }
                caseStart = lineNumber;
                doc = null;
                sentence = null;
                entries = new ArrayList<>();
                continue;
            }
            if (line.startsWith("#")) continue;
            if (id == null) throw DataFile.invalid(p, lineNumber, "数据行缺少样本编号");
            if (line.startsWith("S:")) {
                if (sentence != null || line.substring(2).isBlank()) {
                    throw DataFile.invalid(p, lineNumber, id + " 的句子为空或重复");
                }
                sentence = line.substring(2).strip();
            } else if (line.startsWith("D:")) {
                if (doc != null) throw DataFile.invalid(p, lineNumber, id + " 的文档主体重复");
                doc = line.substring(2).strip();
            } else if (line.startsWith("E:")) {
                entries.add(readEntry(p, lineNumber, id, line.substring(2)));
            } else {
                throw DataFile.invalid(p, lineNumber, id + " 包含未识别的数据行");
            }
        }
        if (id != null) out.add(finishCase(p, caseStart, id, doc, sentence, entries));
        if (out.isEmpty()) throw DataFile.invalid(p, 1, "评测语料为空");
        return out;
    }

    private static Case finishCase(Path p, int lineNumber, String id, String doc, String sentence,
                                   List<Map<String, String>> entries) throws IOException {
        if (sentence == null) throw DataFile.invalid(p, lineNumber, id + " 缺少句子 S:");
        return new Case(id, doc, sentence, entries);
    }

    private static Map<String, String> readEntry(Path p, int lineNumber, String id, String line) throws IOException {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String field : line.split("\\|", -1)) {
            int i = field.indexOf('=');
            if (i <= 0) throw DataFile.invalid(p, lineNumber, id + " 的标注应为 字段=值");
            String key = field.substring(0, i).strip();
            if (!GOLD_FIELDS.contains(key) || fields.putIfAbsent(key, field.substring(i + 1).strip()) != null) {
                throw DataFile.invalid(p, lineNumber, id + " 含未知或重复字段：" + key);
            }
        }
        String cond = fields.getOrDefault("cond", "");
        if (fields.getOrDefault("drug", "").isBlank() || fields.getOrDefault("target", "").isBlank()
                || !Extractor.SUPPORTED_LEVELS.contains(fields.getOrDefault("level", ""))
                || !Set.of("0", "1").contains(cond)) {
            throw DataFile.invalid(p, lineNumber, id + " 缺少药品、对象、有效等级或条件性");
        }
        boolean hasSlot = false;
        for (String slot : SLOTS) {
            String value = fields.getOrDefault(slot, "");
            if (value.isEmpty()) continue;
            for (String item : value.split("\\+", -1)) {
                if (item.isBlank()) throw DataFile.invalid(p, lineNumber, id + " 的 " + slot + " 含空值");
            }
            hasSlot = true;
        }
        if (hasSlot != cond.equals("1")) {
            throw DataFile.invalid(p, lineNumber, id + " 的条件性与条件槽位不一致");
        }
        return fields;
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
