package edu.dsh.ci;

import java.util.ArrayList;
import java.util.List;

/** 文本预处理与分句。 */
public final class Norm {

    private Norm() {}

    /** 全角标点/数字归一化，统一空白。 */
    public static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '（' -> sb.append('(');
                case '）' -> sb.append(')');
                case '【' -> sb.append('[');
                case '】' -> sb.append(']');
                case '\u3000' -> sb.append(' ');
                case '\t', '\r', '\n' -> sb.append(' ');
                default -> sb.append(c);
            }
        }
        return sb.toString().replaceAll("\\s+", " ").strip();
    }

    /**
     * 按句末标点切句，并保留每句的原文（已归一化）。
     * 说明书常见「；」并列，这里视作句末边界；
     * 「】」视作边界，使【禁忌】【注意事项】这类小标题单独成句，不粘到后一句上。
     */
    public static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        String t = normalize(text);
        StringBuilder cur = new StringBuilder();
        for (char c : t.toCharArray()) {
            if (c == '[') {
                // 【禁忌】这类小标题自成一句，不粘到前一句尾部
                flush(out, cur);
                cur.append(c);
                continue;
            }
            if (c == ']') {
                cur.append(c);
                flush(out, cur);
                continue;
            }
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == ';' || c == '!' || c == '?') {
                flush(out, cur);
                continue;
            }
            cur.append(c);
        }
        flush(out, cur);
        return out;
    }

    private static void flush(List<String> out, StringBuilder cur) {
        String s = cur.toString().strip();
        if (!s.isEmpty()) out.add(s);
        cur.setLength(0);
    }

    /**
     * 分句内的次级分句（按逗号切分），返回 [start,end) 区间。
     * 刻意不切「、」：说明书里「肝、肾功能不全」是一个整体条件。
     */
    public static List<int[]> clauses(String s) {
        List<int[]> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '，' || c == ',') {
                out.add(new int[] {start, i});
                start = i + 1;
            }
        }
        out.add(new int[] {start, s.length()});
        return out;
    }

    public static int[] clauseAt(List<int[]> clauses, int offset) {
        for (int[] c : clauses) {
            if (offset >= c[0] && offset < c[1]) return c;
        }
        return clauses.get(clauses.size() - 1);
    }
}
