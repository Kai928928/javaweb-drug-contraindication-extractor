package edu.dsh.ci.web;

import edu.dsh.ci.DrugInfo;
import edu.dsh.ci.Extractor;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * 条件禁忌抽取 Servlet —— MVC 中的控制器（Controller）。
 *
 * 工作流程：
 *   1. 读取表单参数 -> 交给 Service 层处理；
 *   2. 把结果存入 request 域（JSP 内置对象）；
 *   3. 转发（forward）到 result.jsp 显示。
 *
 * 统一入口：只输药名 = 查资料；粘贴说明书 = 抽取（并带出资料）。
 * 适配 Tomcat 8/9（javax.servlet）。
 */
public class ExtractServlet extends HttpServlet {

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
            Extractor extractor = new Extractor(lex);
            DrugInfo pharmacy = DrugInfo.load(info);
            service = new ViewService(extractor, pharmacy);
        } catch (IOException e) {
            throw new ServletException("初始化失败：" + e.getMessage(), e);
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp)
            throws IOException, ServletException {
        req.setCharacterEncoding("UTF-8");
        String text = req.getParameter("text");
        if (text == null || text.isBlank()) {
            resp.sendRedirect(req.getContextPath() + "/index.jsp");
            return;
        }
        text = text.strip();

        String mode;
        List<DrugView> drugs;
        if (service.isPureDrugName(text)) {
            mode = "query";
            drugs = service.queryDrugs(text);
        } else {
            mode = "extract";
            drugs = List.of(service.extractText(text));
        }

        // 把数据放进 request 域，JSP 用 EL / JSTL 读取
        req.setAttribute("mode", mode);
        req.setAttribute("text", text);
        req.setAttribute("drugs", drugs);
        req.setAttribute("pharmacySize", service.pharmacySize());
        req.getRequestDispatcher("/WEB-INF/result.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp)
            throws IOException, ServletException {
        doGet(req, resp);
    }
}
