package edu.dsh.ci.web;

import edu.dsh.ci.DrugInfo;
import edu.dsh.ci.Extractor;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * AJAX 接口 Servlet：输出 JSON，供前端 Vue + AJAX 异步调用。
 * 对应课堂知识：Servlet 编程、AJAX 入门。
 *
 * 请求：GET /api?text=...   （纯药名 = 查资料；说明书 = 抽取）
 * 响应：{"mode":"query|extract","drugs":[{name,category,aliases,form,
 *        sourceBasis,sourceClass,disclaimer,entries:[{drug,level,target,
 *        population,disease,period,comedication,conditional,evidenceHtml,sentenceHtml}],
 *        highlightedLines:[...]}],"pharmacySize":647}
 */
public class ApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private ViewService service;

    @Override
    public void init() throws ServletException {
        String lexDir = getServletContext().getInitParameter("lexiconDir");
        String drugDir = getServletContext().getInitParameter("pharmacyDir");
        Path lex = (lexDir == null || lexDir.isBlank())
                ? Path.of(getServletContext().getRealPath("/WEB-INF/lexicon"))
                : Path.of(lexDir);
        Path info = (drugDir == null || drugDir.isBlank())
                ? Path.of(getServletContext().getRealPath("/WEB-INF/pharmacy/drug_info.tsv"))
                : Path.of(drugDir);
        try {
            service = new ViewService(new Extractor(lex), DrugInfo.load(info));
        } catch (IOException e) {
            throw new ServletException("初始化失败：" + e.getMessage(), e);
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String text = req.getParameter("text");
        if (text == null) text = "";
        text = text.strip();

        StringBuilder sb = new StringBuilder();
        if (text.isEmpty()) {
            sb.append("{\"mode\":\"empty\",\"drugs\":[],\"pharmacySize\":")
              .append(service.pharmacySize()).append('}');
        } else {
            String mode = service.isPureDrugName(text) ? "query" : "extract";
            java.util.List<DrugView> drugs = mode.equals("query")
                    ? service.queryDrugs(text)
                    : java.util.List.of(service.extractText(text));
            sb.append("{\"mode\":\"").append(mode).append("\",\"drugs\":[");
            for (int i = 0; i < drugs.size(); i++) {
                if (i > 0) sb.append(',');
                appendDrug(sb, drugs.get(i));
            }
            sb.append("],\"pharmacySize\":").append(service.pharmacySize()).append('}');
        }

        byte[] b = sb.toString().getBytes(StandardCharsets.UTF_8);
        resp.setContentType("application/json; charset=UTF-8");
        resp.setCharacterEncoding("UTF-8");
        resp.setContentLength(b.length);
        try (OutputStream os = resp.getOutputStream()) {
            os.write(b);
        }
    }

    private void appendDrug(StringBuilder sb, DrugView d) {
        sb.append("{\"name\":").append(q(d.getName()))
          .append(",\"category\":").append(q(d.getCategory()))
          .append(",\"aliases\":").append(q(d.getAliases()))
          .append(",\"form\":").append(q(d.getForm()))
          .append(",\"otcHint\":").append(q(d.getOtcHint()))
          .append(",\"sourceBasis\":").append(q(d.getSourceBasis()))
          .append(",\"sourceClass\":").append(q(d.getSourceClass()))
          .append(",\"disclaimer\":").append(q(d.getDisclaimer()))
          .append(",\"entries\":[");
        for (int i = 0; i < d.getEntries().size(); i++) {
            if (i > 0) sb.append(',');
            EntryView e = d.getEntries().get(i);
            sb.append("{\"drug\":").append(q(e.getDrug()))
              .append(",\"level\":").append(q(e.getLevel()))
              .append(",\"levelClass\":").append(q(e.getLevelClass()))
              .append(",\"target\":").append(q(e.getTarget()))
              .append(",\"population\":").append(q(e.getPopulation()))
              .append(",\"disease\":").append(q(e.getDisease()))
              .append(",\"period\":").append(q(e.getPeriod()))
              .append(",\"comedication\":").append(q(e.getComedication()))
              .append(",\"conditional\":").append(q(e.getConditional()))
              .append(",\"evidenceHtml\":").append(q(e.getEvidenceHtml()))
              .append(",\"slotsText\":").append(q(e.getSlotsText()))
              .append('}');
        }
        sb.append("],\"highlightedLines\":[");
        for (int i = 0; i < d.getHighlightedLines().size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(q(d.getHighlightedLines().get(i)));
        }
        sb.append("]}");
    }

    private static String q(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
