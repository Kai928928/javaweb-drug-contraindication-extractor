package edu.dsh.ci;

import java.util.List;

/** 极简 JSON 序列化（零依赖）。 */
public final class Json {

    private Json() {}

    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    public static String q(String s) {
        return "\"" + escape(s) + "\"";
    }

    public static String arr(List<String> v) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(q(v.get(i)));
        }
        return sb.append(']').toString();
    }

    public static String entries(List<Model.Entry> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            Model.Entry e = list.get(i);
            if (i > 0) sb.append(',');
            sb.append('{')
                    .append("\"drug\":").append(q(e.drug())).append(',')
                    .append("\"level\":").append(q(e.level())).append(',')
                    .append("\"target\":").append(q(e.target())).append(',')
                    .append("\"population\":").append(arr(e.population())).append(',')
                    .append("\"disease\":").append(arr(e.disease())).append(',')
                    .append("\"period\":").append(arr(e.period())).append(',')
                    .append("\"comedication\":").append(arr(e.comedication())).append(',')
                    .append("\"conditional\":").append(e.conditional()).append(',')
                    .append("\"evidence\":").append(q(e.evidence())).append(',')
                    .append("\"sentence\":").append(q(e.sentence())).append(',')
                    .append("\"spans\":[");
            for (int j = 0; j < e.spans().size(); j++) {
                Model.Span s = e.spans().get(j);
                if (j > 0) sb.append(',');
                sb.append('{')
                        .append("\"kind\":").append(q(s.kind())).append(',')
                        .append("\"term\":").append(q(s.term())).append(',')
                        .append("\"start\":").append(s.start()).append(',')
                        .append("\"end\":").append(s.end()).append('}');
            }
            sb.append("]}");
        }
        return sb.append(']').toString();
    }
}
