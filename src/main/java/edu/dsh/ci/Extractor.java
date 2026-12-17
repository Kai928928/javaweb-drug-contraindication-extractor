package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条件禁忌抽取引擎：词典 + 结构模式。
 *
 * <p>处理流程：分句 → 等级触发词定位 → 条件槽位填充（结构 &gt; 词典 &gt; 通用 X 者）
 * → 对象派生 → 绝对/条件判定 → 证据回标。
 */
public final class Extractor {

    static final Set<String> SUPPORTED_LEVELS = Set.of("禁用", "忌用", "慎用");

    private final Lexicon drugs;
    private final Lexicon populations;
    private final Lexicon diseases;
    private final Lexicon periods;
    private final Lexicon comedications;

    private final Map<String, String> levelOf = new LinkedHashMap<>();
    private final Pattern levelRe;

    /** 组合用药框架：与 X 合用 / 和 X 同服 … */
    private static final Pattern P_FRAME_OBJ = Pattern.compile(
            "(?:与|和|同|跟|及)?([^，,。；;、]{1,14}?)(?:合用|同服|并用|联用|同时使用|合并使用|同用|配伍)");
    /** 饮酒 / 乙醇；「酒精中毒」是疾病名，故加否定预查 */
    private static final Pattern P_ALCOHOL = Pattern.compile("饮酒|喝酒|含酒精|酒精(?!中毒)|乙醇");
    private static final Pattern P_STOP_DAYS = Pattern.compile("(停药后|用药后|服药后)(\\d+)(天|日|周|小时)内?");
    private static final Pattern P_PERIOD_FRAME = Pattern.compile("((?:用药|服药|治疗|注射|麻醉|透析)(?:期间|过程中|期内))");
    private static final Pattern P_FEMALE_PERIOD = Pattern.compile("((?:妊娠期|哺乳期|月经期|备孕期)妇女)");
    private static final Pattern P_ZHE = Pattern.compile("([\\u4e00-\\u9fff]{2,18}?)(?:患者|者)");

    /** X 者结构前缀需要剥离的功能词 / 动词。 */
    private static final String[] STOP_PREFIX = {
            "用于", "应用", "服用", "使用", "应", "若", "对", "以及", "或", "和", "与", "并",
            "本品", "该药", "如", "在", "有", "及", "均", "必须", "需", "时", "如果",
            "存在", "伴有", "合并", "患有", "确诊", "出现", "发生", "为"
    };

    /** 结果-条件消歧：紧跟这些谓词的疾病短语是「后果」而非「条件」。 */
    private static final String[] CONSEQUENCE = {"致", "引起", "导致", "诱发", "加重", "造成", "增加", "提高"};

    /** 本身就代表「同服物」的术语，无需合用框架即可进入合并用药槽位。 */
    private static final Set<String> INHERENT_COMED = Set.of("酒精", "乙醇", "西柚汁", "咖啡因");

    /** 判断对象是否为「人/人群」名词，决定是否追加「人群」后缀。 */
    private static final String[] PERSON_SUFFIX = {"妇", "女", "童", "儿", "人", "者", "员"};

    public Extractor(Path lexDir) throws IOException {
        drugs = Lexicon.load(lexDir.resolve("drug.tsv"));
        populations = Lexicon.load(lexDir.resolve("population.tsv"));
        diseases = Lexicon.load(lexDir.resolve("disease.tsv"));
        periods = Lexicon.load(lexDir.resolve("period.tsv"));
        comedications = Lexicon.load(lexDir.resolve("comedication.tsv"));

        Path levelFile = lexDir.resolve("level.tsv");
        int lineNumber = 0;
        for (String raw : Files.readAllLines(levelFile, StandardCharsets.UTF_8)) {
            String line = DataFile.removeInitialBom(raw, ++lineNumber);
            if (DataFile.isIgnored(line)) continue;
            String[] f = line.split("\\|", -1);
            if (f.length != 2 || f[0].isBlank() || !SUPPORTED_LEVELS.contains(f[1].strip())) {
                throw DataFile.invalid(levelFile, lineNumber, "预期非空触发词和禁用、忌用、慎用之一");
            }
            String trigger = f[0].strip();
            String level = f[1].strip();
            String previous = levelOf.putIfAbsent(trigger, level);
            if (previous != null && !previous.equals(level)) {
                throw DataFile.invalid(levelFile, lineNumber, "触发词“" + trigger + "”对应多个等级");
            }
        }
        if (levelOf.isEmpty()) throw DataFile.invalid(levelFile, 1, "等级触发词表为空");
        List<String> terms = new ArrayList<>(levelOf.keySet());
        // 长词优先，避免「不宜使用」被切成「不宜」
        terms.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder sb = new StringBuilder();
        for (String t : terms) {
            if (sb.length() > 0) sb.append('|');
            sb.append(Pattern.quote(t));
        }
        levelRe = Pattern.compile(sb.toString());
    }

    boolean hasLevelTrigger(String text) {
        return levelRe.matcher(text).find();
    }

    String exactDrugName(String text) {
        return drugs.exactCanonical(text);
    }

    public int levelTermCount() {
        return levelOf.size();
    }

    public int lexiconSize() {
        return drugs.size() + populations.size() + diseases.size() + periods.size() + comedications.size();
    }

    /** 把文档主体名称规范化为词典规范名（如「阿司匹林肠溶片」→「阿司匹林」）。 */
    public String canonicalDrug(String name) {
        if (name == null) return null;
        List<Lexicon.Term> t = drugs.findAll(name);
        return t.isEmpty() ? name : t.get(0).canonical();
    }

    /** 一次槽位命中。 */
    private record Claim(int start, int end, String slot, String value, String how) {}

    private static final class Slots {
        final List<String> population = new ArrayList<>();
        final List<String> disease = new ArrayList<>();
        final List<String> period = new ArrayList<>();
        final List<String> comedication = new ArrayList<>();
        final List<Model.Span> spans = new ArrayList<>();

        boolean isEmpty() {
            return population.isEmpty() && disease.isEmpty() && period.isEmpty() && comedication.isEmpty();
        }

        void put(Claim c) {
            List<String> bucket = switch (c.slot()) {
                case "population" -> population;
                case "disease" -> disease;
                case "period" -> period;
                default -> comedication;
            };
            if (!bucket.contains(c.value())) bucket.add(c.value());
            spans.add(new Model.Span(c.slot() + "/" + c.how(), c.value(), c.start(), c.end()));
        }
    }

    /** 整篇文档抽取。 */
    public List<Model.Entry> extractDocument(String text, String docDrug, Model.Config cfg) {
        List<Model.Entry> out = new ArrayList<>();
        for (String s : Norm.sentences(text)) {
            out.addAll(extract(s, docDrug, cfg));
        }
        return out;
    }

    /** 单句抽取：一句可产出多条条目（如「孕妇禁用，儿童慎用」）。 */
    public List<Model.Entry> extract(String sentence, String docDrug, Model.Config cfg) {
        String s = Norm.normalize(sentence);
        List<int[]> cls = Norm.clauses(s);

        List<int[]> levels = new ArrayList<>();
        Matcher lm = levelRe.matcher(s);
        while (lm.find()) levels.add(new int[] {lm.start(), lm.end()});
        if (levels.isEmpty()) return List.of();

        List<Model.Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean multi = levels.size() > 1;

        for (int[] lv : levels) {
            String level = levelOf.get(s.substring(lv[0], lv[1]));
            // 单等级句用整句作上下文；多等级句优先用该等级所在分句，分句无线索时回退整句
            String ctx = s;
            int ctxStart = 0;
            if (multi) {
                int[] c = Norm.clauseAt(cls, lv[0]);
                String raw = s.substring(c[0], c[1]);
                int lead = 0;
                while (lead < raw.length() && raw.charAt(lead) == ' ') lead++;
                String cand = raw.strip();
                if (!cand.isEmpty() && !fillSlots(cand, cfg).isEmpty()) {
                    ctx = cand;
                    ctxStart = c[0] + lead;
                }
            }

            Slots sl = fillSlots(ctx, cfg);
            List<Claim> frames = frameObjects(ctx);
            String drug = pickDrug(ctx, s, frames, docDrug, cfg);
            String target = deriveTarget(sl);
            boolean conditional = !sl.isEmpty();

            List<Model.Span> spans = new ArrayList<>();
            spans.add(new Model.Span("level/等级词典", level, lv[0], lv[1]));
            for (Model.Span sp : sl.spans) {
                spans.add(new Model.Span(sp.kind(), sp.term(), sp.start() + ctxStart, sp.end() + ctxStart));
            }

            Model.Entry e = new Model.Entry(drug, level, target, sl.population, sl.disease, sl.period,
                    sl.comedication, conditional, ctx, s, spans);
            if (seen.add(e.key())) out.add(e);
        }
        return out;
    }

    /**
     * 定位「与 X 合用」中的 X。
     * 取框架内最靠右的术语：紧贴「合用」标记的成分才是组合对象。
     * 候选同时来自合并用药词典与药品词典（如「与辛伐他汀合用」中辛伐他汀未登录合并用药词典）。
     */
    private List<Claim> frameObjects(String ctx) {
        List<Claim> out = new ArrayList<>();
        Matcher fm = P_FRAME_OBJ.matcher(ctx);
        while (fm.find()) {
            String g = fm.group(1);
            if (g == null || g.isBlank()) continue;
            int bestStart = -1;
            int bestEnd = -1;
            String bestVal = null;
            for (Lexicon.Term t : comedications.findAll(g)) {
                if (t.start() > bestStart) {
                    bestStart = t.start();
                    bestEnd = t.end();
                    bestVal = t.canonical();
                }
            }
            for (Lexicon.Term t : drugs.findAll(g)) {
                if (t.start() > bestStart) {
                    bestStart = t.start();
                    bestEnd = t.end();
                    bestVal = t.canonical();
                }
            }
            if (bestVal != null) {
                out.add(new Claim(fm.start(1) + bestStart, fm.start(1) + bestEnd, "comedication",
                        bestVal, "合用框架"));
            }
        }
        return out;
    }

    /**
     * 条件槽位填充，三层优先级：
     * <ol>
     *   <li>锚定结构（合用框架 / 饮酒 / 停药后 N 天 / 期间 / 期妇女）—— 精度最高；</li>
     *   <li>术语词典（疾病 / 人群 / 时段 / 合并用药）—— 覆盖面最广；</li>
     *   <li>通用「X 者」结构 —— 兜住词典未登录的条件。</li>
     * </ol>
     * 低优先级命中与高优先级命中重叠时被丢弃，因此「过敏者」不会被 X 者结构拆成「过敏」。
     */
    private Slots fillSlots(String ctx, Model.Config cfg) {
        Slots sl = new Slots();
        List<Claim> frames = cfg.usePatterns() ? frameObjects(ctx) : List.of();
        List<Claim> anchored = new ArrayList<>();
        List<Claim> dict = new ArrayList<>();
        List<Claim> generic = new ArrayList<>();

        if (cfg.usePatterns()) {
            anchored.addAll(frames);
            Matcher am = P_ALCOHOL.matcher(ctx);
            while (am.find()) anchored.add(new Claim(am.start(), am.end(), "comedication", "酒精", "饮酒模式"));
            Matcher sd = P_STOP_DAYS.matcher(ctx);
            while (sd.find()) {
                anchored.add(new Claim(sd.start(), sd.end(), "period",
                        sd.group(1) + sd.group(2) + sd.group(3) + "内", "停药期间模式"));
            }
            Matcher pf = P_PERIOD_FRAME.matcher(ctx);
            while (pf.find()) anchored.add(new Claim(pf.start(), pf.end(), "period", pf.group(1), "期间模式"));
        }

        if (cfg.usePatterns()) {
            // 「妊娠期妇女 / 哺乳期妇女」这种「期+妇女」结构放在词典层参与最长匹配消解，
            // 否则它会抢走更长的词典术语「孕妇及哺乳期妇女」。
            Matcher fp = P_FEMALE_PERIOD.matcher(ctx);
            while (fp.find()) dict.add(new Claim(fp.start(), fp.end(), "population", fp.group(1), "期妇女模式"));
        }

        if (cfg.useLexicon()) {
            for (Lexicon.Term t : diseases.findAll(ctx)) {
                if (isConsequence(ctx, t.start())) continue;
                dict.add(new Claim(t.start(), t.end(), "disease", t.canonical(), "词典"));
            }
            for (Lexicon.Term t : populations.findAll(ctx)) {
                dict.add(new Claim(t.start(), t.end(), "population", t.canonical(), "词典"));
            }
            for (Lexicon.Term t : periods.findAll(ctx)) {
                dict.add(new Claim(t.start(), t.end(), "period", t.canonical(), "词典"));
            }
            for (Lexicon.Term t : comedications.findAll(ctx)) {
                Claim c = new Claim(t.start(), t.end(), "comedication", t.canonical(), "词典");
                boolean inFrame = frames.stream().anyMatch(f -> f.start() == c.start());
                if (inFrame || INHERENT_COMED.contains(t.canonical())) dict.add(c);
            }
        }

        if (cfg.usePatterns()) {
            Matcher zm = P_ZHE.matcher(ctx);
            while (zm.find()) {
                String cap = cleanCondition(zm.group(1));
                if (cap != null) generic.add(new Claim(zm.start(), zm.end(), "disease", cap, "X者结构"));
            }
        }

        List<Claim> placed = new ArrayList<>();
        for (List<Claim> tier : List.of(anchored, dict, generic)) {
            for (Claim c : sortClaims(tier)) {
                if (overlaps(placed, c)) continue;
                placed.add(c);
            }
        }
        placed.sort(Comparator.comparingInt(Claim::start));
        for (Claim c : placed) sl.put(c);
        return sl;
    }

    private static List<Claim> sortClaims(List<Claim> in) {
        List<Claim> l = new ArrayList<>(in);
        l.sort(Comparator.comparingInt(Claim::start)
                .thenComparing(Comparator.comparingInt(Claim::end).reversed()));
        return l;
    }

    private static boolean overlaps(List<Claim> placed, Claim c) {
        for (Claim p : placed) {
            if (c.start() < p.end() && p.start() < c.end()) return true;
        }
        return false;
    }

    /** 疾病短语是否紧跟「致 / 引起 / 导致 …」等谓词（即为结果而非条件）。 */
    private static boolean isConsequence(String ctx, int start) {
        String pre = ctx.substring(Math.max(0, start - 3), start);
        for (String g : CONSEQUENCE) {
            if (pre.endsWith(g)) return true;
        }
        return false;
    }

    /** 从 X 者结构的捕获串中剥离功能词，得到条件短语。 */
    private static String cleanCondition(String raw) {
        String s = raw;
        int cut = -1;
        for (String sw : STOP_PREFIX) {
            int idx = s.lastIndexOf(sw);
            if (idx >= 0) cut = Math.max(cut, idx + sw.length());
        }
        if (cut > 0 && cut < s.length()) s = s.substring(cut);
        s = s.strip();
        return s.length() < 2 ? null : s;
    }

    private String pickDrug(String ctx, String sentence, List<Claim> frames, String docDrug, Model.Config cfg) {
        String best = scanDrug(ctx, frames);
        if (best == null) best = scanDrug(sentence, frameObjects(sentence));
        if (best != null) return best;
        if (cfg.useDocSubject() && docDrug != null && !docDrug.isBlank()) return docDrug;
        return "未指明药品";
    }

    private String scanDrug(String text, List<Claim> frames) {
        for (Lexicon.Term t : drugs.findAll(text)) {
            boolean isComedObject = frames.stream().anyMatch(f -> f.start() == t.start() && f.end() == t.end());
            if (!isComedObject) return t.canonical();
        }
        return null;
    }

    /** 对象派生：疾病 &gt; 人群 &gt; 合并用药 &gt; 时段 &gt; 全体用药人群。 */
    private static String deriveTarget(Slots sl) {
        if (!sl.disease.isEmpty()) return sl.disease.get(0) + "人群";
        if (!sl.population.isEmpty()) {
            String p = sl.population.get(0);
            return isPersonNoun(p) ? p : p + "人群";
        }
        if (!sl.comedication.isEmpty()) return "合并用药：" + sl.comedication.get(0);
        if (!sl.period.isEmpty()) return sl.period.get(0);
        return "全体用药人群";
    }

    private static boolean isPersonNoun(String p) {
        for (String suf : PERSON_SUFFIX) {
            if (p.endsWith(suf)) return true;
        }
        return false;
    }
}
