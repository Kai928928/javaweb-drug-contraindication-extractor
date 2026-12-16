package edu.dsh.ci;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖本地演示服务器（JDK 内置 com.sun.net.httpserver）。
 * 用于在装有 JDK 的机器上直接演示，不依赖 Tomcat。
 */
public final class DevServer {

    private final Extractor ex;
    private final DrugInfo pharmacy;
    private final String fixtureVersion = System.getProperty("ci.fixtureVersion", "");

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8099;
        Extractor ex = new Extractor(root.resolve("data/lexicon"));
        DrugInfo pharmacy = DrugInfo.load(root.resolve("data/pharmacy/drug_info.tsv"));
        DevServer app = new DevServer(ex, pharmacy);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/extract", app::handleExtract);
        server.createContext("/api/extract", app::handleApi);
        server.createContext("/drug", app::handleDrug);
        server.createContext("/api/drug", app::handleDrugApi);
        server.createContext("/", app::handleIndex);
        server.setExecutor(null);
        server.start();
        System.out.println("条件禁忌抽取演示服务已启动： http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    private DevServer(Extractor ex, DrugInfo pharmacy) {
        this.ex = ex;
        this.pharmacy = pharmacy;
    }

    /**
     * 统一入口：只有一个输入框。
     * - 输入仅药名/商品名 -> 视为查资料，展示药品资料 + 条件禁忌；
     * - 输入说明书文本 -> 从中识别药品并抽取条件禁忌，同时带出该药资料。
     */
    private void handleIndex(HttpExchange x) throws IOException {
        Map<String, String> p = params(x);
        String text = p.getOrDefault("text", "").strip();
        String body;
        if (text.isEmpty()) {
            body = "";
        } else if (isPureDrugName(text)) {
            body = renderDrugDetail(text);
        } else {
            body = renderExtract(text);
        }
        send(x, 200, page(text, body));
    }

    private void handleExtract(HttpExchange x) throws IOException {
        handleIndex(x);
    }

    /** 判定输入是否为「纯药名」：短、无句读标点，且能在资料库命中。 */
    private boolean isPureDrugName(String text) {
        if (text.length() > 24) return false;
        if (text.matches(".*[。！？；;，,、\\n].*")) return false;
        return !pharmacy.search(text, 1).isEmpty();
    }

    private void handleApi(HttpExchange x) throws IOException {
        Map<String, String> p = params(x);
        String text = p.getOrDefault("text", "");
        String doc = p.getOrDefault("drug", "");
        String canon = ex.canonicalDrug(doc.isBlank() ? Render.docName(text) : doc);
        List<Model.Entry> entries = ex.extractDocument(text, canon, Model.Config.FULL);
        String json = "{\"ok\":true,\"drug\":" + Json.q(canon == null ? "" : canon)
                + ",\"count\":" + entries.size() + ",\"entries\":" + Json.entries(entries) + "}";
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        labelFixture(x);
        x.sendResponseHeaders(200, b.length);
        try (OutputStream os = x.getResponseBody()) {
            os.write(b);
        }
    }

    /** 药品资料库查询页：?q=关键词 或 ?cat=药理分类 */
    private void handleDrug(HttpExchange x) throws IOException {
        Map<String, String> p = params(x);
        String q = p.getOrDefault("q", "");
        String cat = p.getOrDefault("cat", "");
        List<DrugInfo.Info> found;
        if (!cat.isBlank()) {
            found = new ArrayList<>();
            for (DrugInfo.Info i : pharmacy.all()) {
                if (cat.equals(i.category())) found.add(i);
                if (found.size() >= 100) break;
            }
        } else {
            found = q.isBlank() ? List.of() : pharmacy.search(q, 100);
        }
        send(x, 200, drugPage(q, cat, found));
    }

    /** 资料库 JSON 接口：/api/drug?q=... */
    private void handleDrugApi(HttpExchange x) throws IOException {
        Map<String, String> p = params(x);
        String q = p.getOrDefault("q", "");
        List<DrugInfo.Info> found = pharmacy.search(q, 100);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"count\":").append(found.size()).append(",\"items\":[");
        for (int i = 0; i < found.size(); i++) {
            DrugInfo.Info d = found.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"name\":").append(Json.q(d.name()))
              .append(",\"aliases\":").append(Json.q(d.aliases()))
              .append(",\"category\":").append(Json.q(d.category()))
              .append(",\"categoryBasis\":").append(Json.q(d.categoryBasis()))
              .append(",\"form\":").append(Json.q(d.form()))
              .append(",\"otcHint\":").append(Json.q(d.otcHint()))
              .append(",\"realContra\":").append(Json.q(d.realContra()))
              .append(",\"spec\":").append(Json.q(d.spec()))
              .append(",\"manufacturer\":").append(Json.q(d.manufacturer()))
              .append(",\"source\":").append(Json.q(d.source())).append('}');
        }
        sb.append("]}");
        byte[] b = sb.toString().getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        labelFixture(x);
        x.sendResponseHeaders(200, b.length);
        try (OutputStream os = x.getResponseBody()) { os.write(b); }
    }

    /** 说明书文本抽取：识别药品 + 抽取条件禁忌，并同时带出该药资料。 */
    private String renderExtract(String text) {
        String doc = Render.docName(text);
        String canon = ex.canonicalDrug(doc);
        List<Model.Entry> entries = ex.extractDocument(text, canon, Model.Config.FULL);
        // 「通用名称」缺失时，从抽取结果里的药名回退作为主体药品
        if ((canon == null || canon.isBlank()) && !entries.isEmpty()) {
            String fromEntry = entries.get(0).drug();
            if (fromEntry != null && !fromEntry.isBlank() && !fromEntry.equals("未指明药品")) {
                canon = ex.canonicalDrug(fromEntry);
            }
        }
        StringBuilder sb = new StringBuilder();

        // 抽取到的主体药品 -> 同时展示资料（查资料与抽取合二为一）
        if (canon != null && !canon.isBlank()) {
            DrugInfo.Info info = pharmacy.get(canon);
            if (info == null) {
                List<DrugInfo.Info> hit = pharmacy.search(canon, 1);
                if (!hit.isEmpty()) info = hit.get(0);
            }
            if (info != null) sb.append(drugBrief(info));
        }

        sb.append("<p class=\"meta\">识别到的文档主体药品：<b>")
          .append(h(canon == null ? "(未识别)" : canon))
          .append("</b>　共抽取 <b>").append(entries.size()).append("</b> 条结构化禁忌条目</p>");

        sb.append("<h2>结构化条目</h2>").append(entryTable(entries));

        sb.append("<h2>原文高亮</h2><div class=\"doc\">");
        for (String s : Norm.sentences(text)) {
            sb.append("<p>").append(Render.markMerged(s, entries,
                    "<mark class=\"lv\">", "</mark>", "<mark class=\"sl\">", "</mark>")).append("</p>");
        }
        sb.append("</div>");

        sb.append("<h2>逐条卡片</h2>");
        int i = 1;
        for (Model.Entry e : entries) {
            sb.append("<div class=\"card\"><div class=\"cardhead\">卡片 ").append(i++).append("</div>");
            sb.append("<div class=\"kv\"><span>药品</span><code>").append(h(e.drug())).append("</code></div>");
            sb.append("<div class=\"kv\"><span>等级</span><b>").append(h(e.level())).append("</b></div>");
            sb.append("<div class=\"kv\"><span>对象</span><code>").append(h(e.target())).append("</code></div>");
            List<String> parts = new ArrayList<>();
            if (!e.population().isEmpty()) parts.add("人群=" + join(e.population()));
            if (!e.disease().isEmpty()) parts.add("疾病=" + join(e.disease()));
            if (!e.period().isEmpty()) parts.add("时段=" + join(e.period()));
            if (!e.comedication().isEmpty()) parts.add("合并用药=" + join(e.comedication()));
            sb.append("<div class=\"kv\"><span>条件槽位</span>")
              .append(parts.isEmpty() ? "<i>（无）→ 无条件（绝对）禁忌</i>" : h(String.join("；", parts)))
              .append("</div>");
            sb.append("<div class=\"kv\"><span>证据原文</span><code>")
              .append(Render.mark(e.sentence(), e.spans(),
                      "<mark class=\"lv\">", "</mark>", "<mark class=\"sl\">", "</mark>"))
              .append("</code></div>");
            sb.append("</div>");
        }
        return sb.toString();
    }

    /** 结构化条目表格：抽取页与资料库查询页共用。 */
    private String entryTable(List<Model.Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table><tr><th>#</th><th>药品</th><th>等级</th><th>对象</th>")
          .append("<th>人群</th><th>疾病</th><th>时段</th><th>合并用药</th><th>条件性</th></tr>");
        int i = 1;
        for (Model.Entry e : entries) {
            String cls = switch (e.level()) {
                case "禁用" -> "lv-jin";
                case "忌用" -> "lv-ji";
                default -> "lv-shen";
            };
            sb.append("<tr><td>").append(i++).append("</td><td>").append(h(e.drug())).append("</td>")
              .append("<td class=\"").append(cls).append("\">").append(h(e.level())).append("</td>")
              .append("<td>").append(h(e.target())).append("</td>")
              .append("<td>").append(h(join(e.population()))).append("</td>")
              .append("<td>").append(h(join(e.disease()))).append("</td>")
              .append("<td>").append(h(join(e.period()))).append("</td>")
              .append("<td>").append(h(join(e.comedication()))).append("</td>")
              .append("<td>").append(e.conditional() ? "条件禁忌" : "<b>无条件(绝对)</b>").append("</td></tr>");
        }
        return sb.append("</table>").toString();
    }

    /** 精简药品资料卡（查资料与抽取两种场景共用）。 */
    private String drugBrief(DrugInfo.Info d) {
        StringBuilder sb = new StringBuilder("<div class=\"drugdetail\"><div class=\"drughead\">");
        sb.append(h(d.name())).append(" <span class=\"cat\">").append(h(d.category())).append("</span></div>");
        sb.append("<div class=\"kv\"><span>别名/商品名</span>").append(h(d.aliases())).append("</div>");
        sb.append("<div class=\"kv\"><span>常见剂型</span>").append(h(d.form())).append("</div>");
        if (!d.otcHint().isBlank()) sb.append("<div class=\"kv\"><span>提示</span>").append(h(d.otcHint())).append("</div>");
        return sb.append("</div>").toString();
    }

    /**
     * 主页面内嵌的药品资料查询：以「条件禁忌」为核心。
     * 有真实说明书语料的药品 -> 现场跑抽取引擎，展示结构化条目 + 原文高亮；
     * 未收录说明书的药品 -> 如实说明。
     */
    private String renderDrugDetail(String q) {
        List<DrugInfo.Info> found = pharmacy.search(q, 20);
        StringBuilder sb = new StringBuilder();
        sb.append("<p class=\"meta\">资料库共 <b>").append(pharmacy.size())
          .append("</b> 种药品，「").append(h(q)).append("」命中 <b>").append(found.size()).append("</b> 条</p>");
        if (found.isEmpty()) {
            sb.append("<p class=\"warn\">未找到匹配的药品，试试通用名或商品名（如 氯雷他定 / 开瑞坦）。</p>");
            return sb.toString();
        }
        for (DrugInfo.Info d : found) {
            sb.append("<div class=\"drugdetail\"><div class=\"drughead\">")
              .append(h(d.name())).append(" <span class=\"cat\">").append(h(d.category())).append("</span></div>");
            sb.append("<div class=\"kv\"><span>别名/商品名</span>").append(h(d.aliases())).append("</div>");
            sb.append("<div class=\"kv\"><span>常见剂型</span>").append(h(d.form())).append("</div>");
            if (!d.otcHint().isBlank()) sb.append("<div class=\"kv\"><span>提示</span>").append(h(d.otcHint())).append("</div>");

            sb.append("<h3>条件禁忌（核心）</h3>");
            if (!d.realContra().isBlank()) {
                List<Model.Entry> entries = ex.extractDocument(d.realContra(), d.name(), Model.Config.FULL);
                String src = d.source();
                String basis;
                String cls;
                if (src.isBlank()) {
                    basis = "来源待核";
                    cls = "unknown";
                } else if (src.contains("真实说明书语料")) {
                    basis = "真实说明书语料";
                    cls = "real";
                } else if (src.contains("自建金标准语料")) {
                    basis = "项目自建金标准标注语料";
                    cls = "gold";
                } else {
                    basis = "分类通识示例（教学级，非该药说明书原文）";
                    cls = "demo";
                }
                sb.append("<p class=\"basis ").append(cls).append("\">语料来源：").append(basis)
                  .append("　·　现场抽取 <b>").append(entries.size()).append("</b> 条结构化禁忌条目</p>");
                sb.append(entryTable(entries));
                sb.append("<div class=\"doc\">");
                for (String s : Norm.sentences(d.realContra())) {
                    sb.append("<p>").append(Render.markMerged(s, entries,
                            "<mark class=\"lv\">", "</mark>", "<mark class=\"sl\">", "</mark>")).append("</p>");
                }
                sb.append("</div>");
                if ("demo".equals(cls)) {
                    sb.append("<p class=\"disclaimer\">⚠ 该药暂无真实说明书语料，上表为按药理分类生成的教材级通识示例，"
                            + "仅用于演示抽取算法，<b>不可用于真实用药决策</b>。</p>");
                }
            } else {
                sb.append("<p class=\"warn\">资料库暂无该药条件禁忌语料。")
                  .append("请在下方粘贴该药说明书文本并抽取，即可得到结构化的条件禁忌。</p>");
            }
            sb.append("<div class=\"src\">").append(d.source().isBlank() ? "来源待核" : h(d.source()))
              .append("</div></div>");
        }
        return sb.toString();
    }

    private static String join(List<String> v) {
        return v.isEmpty() ? "" : String.join("+", v);
    }

    private String page(String text, String body) {
        return """
                <!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
                <title>药品条件禁忌结构化抽取</title>
                <style>
                body{font-family:"Microsoft YaHei",system-ui,sans-serif;margin:24px;background:#f6f7f9;color:#1f2328}
                h1{font-size:20px} h2{font-size:16px;margin-top:24px;border-left:4px solid #2f6feb;padding-left:8px}
                form{background:#fff;padding:16px;border-radius:8px;box-shadow:0 1px 3px rgba(0,0,0,.08)}
                textarea{width:100%;height:120px;font-family:inherit;font-size:14px;padding:8px;box-sizing:border-box}
                button{margin-top:8px;padding:8px 18px;font-size:14px;background:#2f6feb;color:#fff;border:0;border-radius:6px;cursor:pointer}
                table{border-collapse:collapse;background:#fff;width:100%;font-size:13px}
                th,td{border:1px solid #dcdfe4;padding:6px 8px;text-align:left}
                th{background:#eef1f6}
                .lv-jin{color:#c62828;font-weight:700}.lv-ji{color:#e07b00;font-weight:700}.lv-shen{color:#1565c0;font-weight:700}
                mark.lv{background:#ffe08a;font-weight:700}
                mark.sl{background:#bfe3ff}
                .doc{background:#fff;padding:10px 14px;border-radius:8px;line-height:1.9;font-size:14px}
                .card{background:#fff;border-radius:8px;padding:10px 14px;margin:8px 0;box-shadow:0 1px 2px rgba(0,0,0,.06)}
                .cardhead{font-weight:700;color:#2f6feb;margin-bottom:6px}
                .kv{display:flex;gap:10px;padding:2px 0;font-size:13px}
                .kv>span{color:#666;min-width:72px}
                code{background:#f2f4f8;padding:1px 5px;border-radius:4px;font-family:Consolas,monospace}
                .meta{font-size:13px;color:#444}.warn{color:#c62828}
                .legend{font-size:12px;color:#666;margin-top:6px}
                .drugdetail{background:#fff;border-radius:8px;padding:12px 16px;margin:10px 0;box-shadow:0 1px 2px rgba(0,0,0,.06)}
                .drughead{font-size:16px;font-weight:700;color:#2f6feb;margin-bottom:8px}
                .cat{font-size:12px;font-weight:400;color:#fff;background:#2f6feb;padding:2px 8px;border-radius:10px;margin-left:6px}
                .drugdetail h3{font-size:14px;margin:14px 0 6px;border-left:4px solid #c62828;padding-left:8px;color:#c62828}
                .q{color:#2f6feb}
                .basis{font-size:12px;padding:5px 10px;border-radius:5px;display:inline-block;margin:4px 0 8px}
                .basis.real{background:#e8f5e9;color:#2e7d32}
                .basis.gold{background:#e3f2fd;color:#1565c0}
                .basis.demo{background:#fff3e0;color:#e65100}
                .disclaimer{font-size:12px;color:#c62828;background:#fff5f5;padding:8px 10px;border-radius:5px;margin-top:8px}
                .src{font-size:11px;color:#999;margin-top:8px;border-top:1px dashed #eee;padding-top:6px}
                </style></head><body>
                <h1>药品说明书「条件禁忌」结构化抽取</h1>
                %FIXTURE%
                <p class="legend">只输入药名即查资料；粘贴说明书文本则识别药品并抽取条件禁忌。抽取结果同时带出该药资料。</p>
                <form method="post" action="/extract">
                <textarea name="text" placeholder="输入药名（如 氯雷他定 / 开瑞坦），或粘贴一段说明书文本">%TEXT%</textarea>
                <button type="submit">查询 / 抽取</button>
                </form>
                %BODY%
                </body></html>
                """.replace("%FIXTURE%", fixtureNotice()).replace("%TEXT%", h(text)).replace("%BODY%", body);
    }

    /** 药品资料库页面：搜索框 + 分类筛选 + 结果卡片。 */
    private String drugPage(String q, String cat, List<DrugInfo.Info> found) {
        StringBuilder cards = new StringBuilder();
        if (found.isEmpty()) {
            cards.append("<p class='empty'>")
                 .append(q.isBlank() && cat.isBlank()
                         ? "输入药名（如 氯雷他定 / 开瑞坦）或选择药理分类开始查询。"
                         : "未找到匹配的药品，试试通用名或商品名。")
                 .append("</p>");
        } else {
            for (DrugInfo.Info d : found) {
                cards.append("<div class='drug'><div class='drughead'>")
                     .append(h(d.name())).append(" <span class='cat'>").append(h(d.category())).append("</span></div>");
                row(cards, "别名", d.aliases());
                row(cards, "分类依据", d.categoryBasis());
                row(cards, "常见剂型", d.form());
                if (!d.otcHint().isBlank()) row(cards, "提示", d.otcHint());
                if (!d.realContra().isBlank()) {
                    cards.append("<div class='kv'><span>真实禁忌语料</span><div class='contra'>")
                         .append(h(d.realContra())).append("</div></div>");
                } else {
                    cards.append("<div class='kv'><span>禁忌要点</span><i>暂无说明书语料（未编造）</i></div>");
                }
                row(cards, "规格", d.spec().isBlank() ? "待从权威说明书导入" : d.spec());
                row(cards, "厂家", d.manufacturer().isBlank() ? "待从权威说明书导入" : d.manufacturer());
                cards.append("<div class='src'>").append(h(d.source())).append("</div></div>");
            }
        }
        StringBuilder catOpts = new StringBuilder("<option value=''>全部药理分类</option>");
        for (String c : pharmacy.categories()) {
            catOpts.append("<option value='").append(h(c)).append("'")
                   .append(c.equals(cat) ? " selected" : "").append(">").append(h(c)).append("</option>");
        }
        return """
                <!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
                <title>药品资料库 - 条件禁忌抽取</title>
                <style>
                body{font-family:"Microsoft YaHei",system-ui,sans-serif;margin:24px;background:#f6f7f9;color:#1f2328}
                h1{font-size:20px} a{color:#2f6feb;text-decoration:none}
                .bar{background:#fff;padding:16px;border-radius:8px;box-shadow:0 1px 3px rgba(0,0,0,.08);display:flex;gap:10px;flex-wrap:wrap;align-items:center}
                input[type=text]{padding:7px;font-size:14px;width:260px;border:1px solid #dcdfe4;border-radius:5px}
                select{padding:7px;font-size:14px;border:1px solid #dcdfe4;border-radius:5px}
                button{padding:8px 18px;font-size:14px;background:#2f6feb;color:#fff;border:0;border-radius:6px;cursor:pointer}
                .meta{font-size:13px;color:#666;margin:12px 0}
                .drug{background:#fff;border-radius:8px;padding:12px 16px;margin:10px 0;box-shadow:0 1px 2px rgba(0,0,0,.06)}
                .drughead{font-size:16px;font-weight:700;color:#2f6feb;margin-bottom:8px}
                .cat{font-size:12px;font-weight:400;color:#fff;background:#2f6feb;padding:2px 8px;border-radius:10px;margin-left:6px}
                .kv{display:flex;gap:10px;padding:3px 0;font-size:13px}
                .kv>span{color:#666;min-width:88px;flex-shrink:0}
                .contra{background:#fff8e1;padding:6px 10px;border-radius:5px;line-height:1.7;font-size:13px}
                .src{font-size:11px;color:#999;margin-top:8px;border-top:1px dashed #eee;padding-top:6px}
                .empty{background:#fff;padding:24px;border-radius:8px;color:#666;text-align:center}
                .note{font-size:12px;color:#888;margin-top:16px;line-height:1.7}
                </style></head><body>
                <h1>药品资料库 <a href="/">← 返回抽取</a></h1>
                %FIXTURE%
                <form class="bar" method="get" action="/drug">
                  <input type="text" name="q" value="%Q%" placeholder="输入药名或别名，如 氯雷他定 / 开瑞坦">
                  <select name="cat">%CATS%</select>
                  <button type="submit">查询</button>
                </form>
                <p class="meta">共 %TOTAL% 种药品，本次命中 <b>%HIT%</b> 条</p>
                %CARDS%
                <p class="note">数据严谨性说明：药名/别名来自抽取词典；药理分类与剂型为依据通用名构词规律的教学级推断；
                禁忌要点仅来自项目内真实说明书语料（未收录者如实留空，不编造）；规格与厂家留空待从权威说明书导入。
                本资料库不可用于真实用药决策。</p>
                </body></html>
                """
                .replace("%FIXTURE%", fixtureNotice())
                .replace("%Q%", h(q))
                .replace("%CATS%", catOpts.toString())
                .replace("%TOTAL%", String.valueOf(pharmacy.size()))
                .replace("%HIT%", String.valueOf(found.size()))
                .replace("%CARDS%", cards.toString());
    }

    private static void row(StringBuilder sb, String label, String value) {
        if (value != null && !value.isBlank()) {
            sb.append("<div class='kv'><span>").append(label).append("</span>")
              .append(h(value)).append("</div>");
        }
    }

    private static Map<String, String> params(HttpExchange x) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        String q = x.getRequestURI().getRawQuery();
        if (q != null) parseInto(q, m);
        if ("POST".equalsIgnoreCase(x.getRequestMethod())) {
            parseInto(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), m);
        }
        return m;
    }

    private static void parseInto(String s, Map<String, String> m) {
        for (String kv : s.split("&")) {
            if (kv.isEmpty()) continue;
            int i = kv.indexOf('=');
            String k = i < 0 ? kv : kv.substring(0, i);
            String v = i < 0 ? "" : kv.substring(i + 1);
            m.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
    }

    private String fixtureNotice() {
        return fixtureVersion.isBlank() ? "" :
                "<p>教学数据 " + h(fixtureVersion) + "。药品名和示例内容为虚构。</p>";
    }

    private void labelFixture(HttpExchange x) {
        if (!fixtureVersion.isBlank()) {
            x.getResponseHeaders().set("X-Data-Version", fixtureVersion);
            x.getResponseHeaders().set("X-Data-Source", "teaching");
        }
    }

    private void send(HttpExchange x, int code, String html) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        labelFixture(x);
        x.sendResponseHeaders(code, b.length);
        try (OutputStream os = x.getResponseBody()) {
            os.write(b);
        }
    }

    private static String h(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
