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
 * 药品资料库：加载 data/pharmacy/drug_info.tsv，提供按名称 / 别名 / 分类的检索。
 *
 * <p>数据来源与严谨性见 TSV 的「数据来源」列：药名与别名来自 drug.tsv；
 * 药理分类与剂型为构词规律推断（教学级）；禁忌要点仅来自真实说明书语料；
 * 规格与厂家留空待导入。本类不编造任何数据。
 */
public final class DrugInfo {

    /** 一条药品资料，字段与 drug_info.tsv 表头一一对应。 */
    public record Info(
            String name,
            String aliases,
            String category,
            String categoryBasis,
            String form,
            String otcHint,
            String realContra,
            String spec,
            String manufacturer,
            String source) {

        public List<String> aliasList() {
            List<String> out = new ArrayList<>();
            if (aliases == null || aliases.isBlank()) return out;
            for (String a : aliases.split(",")) {
                if (!a.isBlank()) out.add(a.strip());
            }
            return out;
        }
    }

    private final Map<String, Info> byName = new LinkedHashMap<>();

    /** 从资料库文件加载。 */
    public static DrugInfo load(Path file) throws IOException {
        DrugInfo db = new DrugInfo();
        boolean header = true;
        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (header) { header = false; continue; }   // 跳过表头
            String[] f = line.split("\t", -1);
            if (f.length < 10) continue;
            Info info = new Info(f[0].strip(), f[1].strip(), f[2].strip(), f[3].strip(),
                    f[4].strip(), f[5].strip(), f[6].strip(), f[7].strip(), f[8].strip(), f[9].strip());
            db.byName.put(info.name(), info);
        }
        return db;
    }

    public int size() {
        return byName.size();
    }

    /** 精确按规范名取。 */
    public Info get(String name) {
        return byName.get(name);
    }

    /**
     * 综合检索：命中规范名 / 别名 / 药理分类即返回。
     * 规范名与别名精确匹配优先，分类用包含匹配；结果最多返回 limit 条。
     */
    public List<Info> search(String keyword, int limit) {
        List<Info> out = new ArrayList<>();
        if (keyword == null || keyword.isBlank()) return out;
        String q = keyword.strip();
        // 1) 规范名 / 别名精确命中
        for (Info i : byName.values()) {
            if (i.name().equals(q) || i.aliasList().contains(q)) {
                out.add(i);
                if (out.size() >= limit) return out;
            }
        }
        // 2) 名称 / 别名包含
        for (Info i : byName.values()) {
            if (out.contains(i)) continue;
            if (i.name().contains(q) || i.aliasList().stream().anyMatch(a -> a.contains(q))) {
                out.add(i);
                if (out.size() >= limit) return out;
            }
        }
        // 3) 分类 / 剂型包含
        for (Info i : byName.values()) {
            if (out.contains(i)) continue;
            if ((i.category() != null && i.category().contains(q))
                    || (i.form() != null && i.form().contains(q))) {
                out.add(i);
                if (out.size() >= limit) return out;
            }
        }
        return out;
    }

    /** 所有药理分类（供前端下拉筛选）。 */
    public List<String> categories() {
        List<String> out = new ArrayList<>();
        for (Info i : byName.values()) {
            if (!out.contains(i.category())) out.add(i.category());
        }
        out.sort(String::compareTo);
        return out;
    }

    /** 全部药品（供分类筛选）。 */
    public List<Info> all() {
        return new ArrayList<>(byName.values());
    }
}
