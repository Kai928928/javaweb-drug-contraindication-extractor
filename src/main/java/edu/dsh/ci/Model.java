package edu.dsh.ci;

import java.util.List;

/** 药学禁忌结构化语义框架的数据模型。 */
public final class Model {

    private Model() {}

    /** 原文中的证据片段（用于前端高亮）。 */
    public record Span(String kind, String term, int start, int end) {}

    /**
     * 抽取配置。用于消融实验：
     * useLexicon  = 是否启用词典槽位识别
     * usePatterns = 是否启用「X 者 / 期间 / 合用」等结构模式
     * useDocSubject = 句中无药品名时是否回退到文档主体药品
     */
    public record Config(boolean useLexicon, boolean usePatterns, boolean useDocSubject) {
        public static final Config FULL = new Config(true, true, true);

        public Config withoutPatterns() {
            return new Config(useLexicon, false, useDocSubject);
        }

        public Config withoutLexicon() {
            return new Config(false, usePatterns, useDocSubject);
        }
    }

    /**
     * 一条结构化禁忌条目：
     * 药品 × 等级 × 对象 × 条件槽位{人群, 疾病, 时段, 合并用药} + 条件性 + 证据。
     */
    public record Entry(
            String drug,
            String level,
            String target,
            List<String> population,
            List<String> disease,
            List<String> period,
            List<String> comedication,
            boolean conditional,
            String evidence,
            String sentence,
            List<Span> spans) {

        /** 用于条目级精确匹配（含对象字段）。 */
        public String key() {
            return String.join("\u0001", drug, level, join(population), join(disease), join(period),
                    join(comedication), conditional ? "条件" : "无条件", target);
        }

        /** 用于字段级比较（不含派生出来的对象字段）。 */
        public String keyWithoutTarget() {
            return String.join("\u0001", drug, level, join(population), join(disease), join(period),
                    join(comedication), conditional ? "条件" : "无条件");
        }

        private static String join(List<String> v) {
            return String.join("+", v);
        }
    }
}
