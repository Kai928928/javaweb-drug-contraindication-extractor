package edu.dsh.ci;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 证据原文高亮渲染（Markdown / HTML 共用）。 */
public final class Render {

    private Render() {}

    /** 在句子上按 span 打标记；等级用 levelOpen/Close，条件槽位用 slotOpen/Close。 */
    public static String mark(String sentence, List<Model.Span> spans,
                              String levelOpen, String levelClose, String slotOpen, String slotClose) {
        List<Model.Span> l = new ArrayList<>(spans);
        l.removeIf(s -> s.start() < 0 || s.end() > sentence.length() || s.start() >= s.end());
        l.sort(Comparator.comparingInt(Model.Span::start).thenComparing(Comparator.comparingInt(Model.Span::end).reversed()));
        StringBuilder sb = new StringBuilder();
        int cur = 0;
        for (Model.Span s : l) {
            if (s.start() < cur) continue;
            sb.append(sentence, cur, s.start());
            boolean isLevel = s.kind().startsWith("level");
            sb.append(isLevel ? levelOpen : slotOpen)
              .append(sentence, s.start(), s.end())
              .append(isLevel ? levelClose : slotClose);
            cur = s.end();
        }
        sb.append(sentence.substring(cur));
        return sb.toString();
    }

    /** 把多条条目的 span 合并，渲染整句高亮（同一位置只标一次）。 */
    public static String markMerged(String sentence, List<Model.Entry> entries,
                                    String levelOpen, String levelClose, String slotOpen, String slotClose) {
        Map<String, Model.Span> uniq = new LinkedHashMap<>();
        for (Model.Entry e : entries) {
            if (!e.sentence().equals(sentence)) continue;
            for (Model.Span s : e.spans()) {
                uniq.putIfAbsent(s.start() + ":" + s.end() + ":" + (s.kind().startsWith("level") ? "L" : "S"),
                        new Model.Span(s.kind().startsWith("level") ? "level" : "slot", s.term(), s.start(), s.end()));
            }
        }
        return mark(sentence, new ArrayList<>(uniq.values()), levelOpen, levelClose, slotOpen, slotClose);
    }

    /** 从「【药品名称】通用名称：X」之类文本中取文档主体药品。 */
    public static String docName(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("通用名称\\s*[：:]\\s*([\\u4e00-\\u9fffA-Za-z0-9]+)")
                .matcher(text);
        if (m.find()) return m.group(1);
        return null;
    }
}
