package edu.dsh.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ResourceValidationCheck {
    public static void main(String[] args) throws IOException {
        Path data = Path.of(args[0], "data");
        Path lexicon = data.resolve("lexicon");
        Path pharmacy = data.resolve("pharmacy/drug_info.tsv");
        Path level = lexicon.resolve("level.tsv");
        Path drugs = lexicon.resolve("drug.tsv");
        Path badPharmacy = Path.of(args[0], "drug_info.tsv");

        DrugInfo info = DrugInfo.load(pharmacy);
        if (info.size() != 2 || info.get("乙药") == null || !info.get("乙药").source().isEmpty()) {
            throw new AssertionError("末列为空的药品资料应保留");
        }
        var rows = Files.readAllLines(pharmacy);
        String header = rows.get(0);
        String first = rows.get(1);
        String second = rows.get(2);
        Files.writeString(badPharmacy, "\uFEFF" + header + "\n" + first + "\n" + second + "\n");
        if (DrugInfo.load(badPharmacy).size() != 2) throw new AssertionError("应支持首字段 BOM");
        Files.writeString(badPharmacy, header + "\n" + second.substring(0, second.length() - 1));
        reject(() -> DrugInfo.load(badPharmacy), "drug_info.tsv:2", "实际 9 列");
        Files.writeString(badPharmacy, header + "\n" + first + "\t");
        reject(() -> DrugInfo.load(badPharmacy), "drug_info.tsv:2", "实际 11 列");
        Files.writeString(badPharmacy, header + "\n" + first + "\n" + second.replace("乙片", "甲片"));
        reject(() -> DrugInfo.load(badPharmacy), "drug_info.tsv:3", "同时指向");
        Files.writeString(badPharmacy, header + "\n" + second.replaceFirst("乙药", ""));
        reject(() -> DrugInfo.load(badPharmacy), "drug_info.tsv:2", "规范名为空");
        Files.writeString(badPharmacy, header + "\n" + first + "\n" + first.replace("片剂", "胶囊"));
        reject(() -> DrugInfo.load(badPharmacy), "drug_info.tsv:3", "资料行冲突");

        String originalDrugs = Files.readString(drugs);
        String originalLevels = Files.readString(level);
        try {
            Files.writeString(drugs, "甲药|别称\n乙药|别称\n");
            reject(() -> new Extractor(lexicon), "drug.tsv:2", "同时指向");
            Files.writeString(drugs, originalDrugs);
            Files.writeString(level, "# empty\n");
            reject(() -> new Extractor(lexicon), "level.tsv:1", "触发词表为空");
            Files.writeString(level, "禁用|任意\n");
            reject(() -> new Extractor(lexicon), "level.tsv:1", "预期非空触发词");
            Files.writeString(level, "避免|忌用\n避免|禁用\n");
            reject(() -> new Extractor(lexicon), "level.tsv:2", "对应多个等级");
            Files.delete(level);
            reject(() -> new Extractor(lexicon), "level.tsv", "");
        } finally {
            Files.writeString(drugs, originalDrugs);
            Files.writeString(level, originalLevels);
        }
        System.out.println("药品资料、词典和等级表校验通过。");
    }

    private static void reject(CheckedInput input, String location, String reason) throws IOException {
        try {
            input.read();
        } catch (IOException e) {
            if (e.getMessage().contains(location) && e.getMessage().contains(reason)) return;
            throw new AssertionError("错误位置或原因不符", e);
        }
        throw new AssertionError("应拒绝 " + location);
    }

    @FunctionalInterface
    private interface CheckedInput {
        void read() throws IOException;
    }
}
