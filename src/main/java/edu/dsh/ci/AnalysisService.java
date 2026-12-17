package edu.dsh.ci;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** Shared workflow for the JDK demonstration server and the Servlet adapters. */
public final class AnalysisService {
    private static final int QUERY_LIMIT = 20;
    private static final Pattern TEXT_CLUES = Pattern.compile("[。！？.!?；;，,、\\r\\n【】\\[\\]]|通用名称\\s*[：:]");
    private static final Pattern DRUG_HEADER = Pattern.compile(
            "(?m)(?:^|(?<=[。！？；;】\\]]))[\\p{Zs}\\t]*(?:【药品名称】[\\p{Zs}\\t]*)?"
                    + "通用名称[\\p{Zs}\\t]*[：:][\\p{Zs}\\t]*([\\p{L}\\p{N}]+)");

    public enum Mode {
        EMPTY, AUTO, QUERY, EXTRACT;

        public String code() { return name().toLowerCase(Locale.ROOT); }

        public static Mode fromParameter(String value) {
            if ("query".equals(value)) return QUERY;
            if ("extract".equals(value)) return EXTRACT;
            return AUTO;
        }
    }

    public enum Source {
        INPUT("用户提交文本"),
        REAL("真实说明书语料"),
        GOLD("项目自建金标准标注语料"),
        DEMO("分类通识示例（教学级）"),
        UNKNOWN("来源待核");

        private final String label;

        Source(String label) { this.label = label; }
        public String label() { return label; }
        public String code() { return name().toLowerCase(Locale.ROOT); }
    }

    public record Sentence(String text, List<Model.Entry> entries) {}

    public record Document(String sourceText, String subject, String name, List<String> titleDrugs,
                           DrugInfo.Info profile, Source evidenceSource, boolean candidate,
                           List<Sentence> sentences, List<String> warnings) {
        public Source profileSource() { return classifySource(profile); }

        public List<Model.Entry> entries() {
            return sentences.stream().flatMap(sentence -> sentence.entries().stream()).toList();
        }
    }

    public record Result(Mode mode, List<Document> documents) {}

    private final Extractor extractor;
    private final DrugInfo pharmacy;
    private final BiFunction<String, String, List<Model.Entry>> analyzeSentence;

    public AnalysisService(Extractor extractor, DrugInfo pharmacy) {
        this(extractor, pharmacy, (sentence, subject) -> extractor.extract(sentence, subject, Model.Config.FULL));
    }

    AnalysisService(Extractor extractor, DrugInfo pharmacy,
                    BiFunction<String, String, List<Model.Entry>> analyzeSentence) {
        this.extractor = extractor;
        this.pharmacy = pharmacy;
        this.analyzeSentence = analyzeSentence;
    }

    public Result analyze(String text, String manualDrug, Mode requested) {
        String original = Objects.requireNonNullElse(text, "");
        if (original.isBlank()) return new Result(Mode.EMPTY, List.of());
        String query = original.strip();
        if (requested == Mode.QUERY || requested == Mode.AUTO && isQueryCandidate(query, manualDrug)) {
            List<DrugInfo.Info> matches = pharmacy.search(query, QUERY_LIMIT);
            if (requested == Mode.QUERY || !matches.isEmpty()) {
                return new Result(Mode.QUERY, matches.stream().map(info -> lookup(info, query)).toList());
            }
        }
        return new Result(Mode.EXTRACT, List.of(extract(original, manualDrug)));
    }

    public boolean wouldQuery(String text) {
        if (text == null || text.isBlank()) return false;
        String query = text.strip();
        return isQueryCandidate(query, null) && !pharmacy.search(query, 1).isEmpty();
    }

    private boolean isQueryCandidate(String query, String manualDrug) {
        return (manualDrug == null || manualDrug.isBlank()) && query.length() <= 24
                && !TEXT_CLUES.matcher(query).find() && !extractor.hasLevelTrigger(query);
    }

    public Document extract(String text, String manualDrug) {
        return readDocument(Objects.requireNonNullElse(text, ""), canonical(manualDrug), null, false, Source.INPUT);
    }

    private Document lookup(DrugInfo.Info info, String query) {
        boolean candidate = !info.name().equals(query) && !info.aliasList().contains(query);
        Source provenance = info.realContra().isBlank() ? Source.UNKNOWN : classifySource(info);
        return readDocument(info.realContra(), info.name(), info, candidate, provenance);
    }

    private Document readDocument(String text, String preferred, DrugInfo.Info knownProfile,
                                  boolean candidate, Source evidenceSource) {
        List<Sentence> sentences = new ArrayList<>();
        Set<String> titles = new LinkedHashSet<>();
        List<String> warnings = new ArrayList<>();
        var headers = DRUG_HEADER.matcher(text);
        String current = preferred;
        int cursor = 0;
        while (headers.find()) {
            appendSentences(sentences, text.substring(cursor, headers.start()), current);
            String title = canonical(headers.group(1));
            if (titles.add(title) && !preferred.isEmpty() && !preferred.equals(title)) {
                warnings.add("指定药品“" + preferred + "”与标题“" + title + "”不同，缺省主体沿用指定药品。");
            }
            current = preferred.isEmpty() ? title : preferred;
            sentences.add(new Sentence(Norm.normalize(headers.group()), List.of()));
            cursor = headers.end();
        }
        appendSentences(sentences, text.substring(cursor), current);

        String subject = preferred;
        if (subject.isEmpty() && titles.size() == 1) subject = titles.iterator().next();
        String name = subject;
        if (name.isEmpty()) {
            Set<String> mentions = new LinkedHashSet<>(titles);
            for (Sentence sentence : sentences) {
                for (Model.Entry entry : sentence.entries()) {
                    if (!"未指明药品".equals(entry.drug())) mentions.add(entry.drug());
                }
            }
            if (mentions.size() == 1) name = mentions.iterator().next();
        }
        DrugInfo.Info profile = knownProfile != null ? knownProfile : pharmacy.get(name);
        if (knownProfile != null && text.isBlank()) warnings.add("资料库暂无该药的说明书文本。");
        return new Document(text, subject, name, List.copyOf(titles), profile, evidenceSource, candidate,
                List.copyOf(sentences), List.copyOf(warnings));
    }

    private void appendSentences(List<Sentence> result, String text, String subject) {
        for (String sentence : Norm.sentences(text)) {
            result.add(new Sentence(sentence, List.copyOf(analyzeSentence.apply(sentence, subject))));
        }
    }

    private String canonical(String name) {
        if (name == null || name.isBlank()) return "";
        String value = name.strip();
        String term = extractor.exactDrugName(value);
        if (term != null) return term;
        DrugInfo.Info profile = pharmacy.findExact(value);
        return profile == null ? value : profile.name();
    }

    private static Source classifySource(DrugInfo.Info profile) {
        if (profile == null) return Source.UNKNOWN;
        String source = profile.source();
        if (source.contains("分类通识示例") || source.contains("教学示例") || source.contains("教材级")) {
            return Source.DEMO;
        }
        if (source.contains("自建金标准语料")) return Source.GOLD;
        if (source.contains("真实说明书语料") && !source.contains("非真实") && !source.contains("无真实")) {
            return Source.REAL;
        }
        return Source.UNKNOWN;
    }
}
