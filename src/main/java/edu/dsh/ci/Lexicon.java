package edu.dsh.ci;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 术语词典：支持「规范名|别名1,别名2」两列格式，也支持单列格式。
 * 匹配采用「非重叠最长匹配」：同一位置优先取更长的术语，
 * 例如「孕妇及哺乳期妇女」不会被切成「孕妇」+「哺乳期妇女」。
 */
public final class Lexicon {

    /** 一次术语命中：canonical 为规范名，surface 为原文表面形式。 */
    public record Term(String canonical, String surface, int start, int end) {}

    private final Map<String, String> canonicalOf = new LinkedHashMap<>();
    private final List<String> surfaces = new ArrayList<>();

    public void add(String canonical, String surface) {
        if (surface == null) return;
        String s = surface.strip();
        if (s.isEmpty()) return;
        canonicalOf.putIfAbsent(s, canonical);
    }

    public void build() {
        surfaces.clear();
        surfaces.addAll(canonicalOf.keySet());
        surfaces.sort(Comparator.comparingInt(String::length).reversed());
    }

    public int size() {
        return canonicalOf.size();
    }

    String exactCanonical(String surface) {
        return canonicalOf.get(surface);
    }

    public static Lexicon load(Path path) throws IOException {
        Lexicon lx = new Lexicon();
        int lineNumber = 0;
        for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String line = DataFile.removeInitialBom(raw, ++lineNumber);
            if (DataFile.isIgnored(line)) continue;
            String[] f = line.split("\\|", -1);
            String canonical = f[0].strip();
            if (f.length > 2 || canonical.isEmpty()) {
                throw DataFile.invalid(path, lineNumber, "词典应为非空规范名及可选的别名列");
            }
            lx.addChecked(canonical, canonical, path, lineNumber);
            if (f.length > 1) {
                for (String alias : f[1].split(",")) {
                    lx.addChecked(canonical, alias.strip(), path, lineNumber);
                }
            }
        }
        if (lx.size() == 0) throw DataFile.invalid(path, 1, "词典为空");
        lx.build();
        return lx;
    }

    private void addChecked(String canonical, String surface, Path path, int lineNumber) throws IOException {
        if (surface.isEmpty()) return;
        String previous = canonicalOf.get(surface);
        if (previous != null && !previous.equals(canonical)) {
            throw DataFile.invalid(path, lineNumber,
                    "术语“" + surface + "”同时指向“" + previous + "”和“" + canonical + "”");
        }
        add(canonical, surface);
    }

    /** 非重叠最长匹配，结果按出现位置升序。 */
    public List<Term> findAll(String text) {
        List<Term> raw = new ArrayList<>();
        for (String s : surfaces) {
            int from = 0;
            while (from <= text.length() - s.length()) {
                int i = text.indexOf(s, from);
                if (i < 0) break;
                raw.add(new Term(canonicalOf.get(s), s, i, i + s.length()));
                from = i + 1;
            }
        }
        raw.sort(Comparator.comparingInt(Term::start)
                .thenComparing(Comparator.comparingInt(Term::end).reversed()));
        List<Term> out = new ArrayList<>();
        int cursor = 0;
        for (Term t : raw) {
            if (t.start() >= cursor) {
                out.add(t);
                cursor = t.end();
            }
        }
        return out;
    }
}
