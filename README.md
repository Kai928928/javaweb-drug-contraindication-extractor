# 药品说明书条件禁忌结构化抽取

JavaWeb 课程项目。系统使用词典和结构规则从中文药品说明书提取禁用、忌用和慎用条目，记录人群、疾病、时段及合并用药条件，并用字符区间定位原文证据。

## 开发与验收

后续优化和开发统一遵循 [项目优化方案与开发规范](DEVELOPMENT_PLAN.md)。从[任务台账](DEVELOPMENT_PLAN.md#status)选择任务，可在[可运行附录](DEVELOPMENT_PLAN.md#repro)复现六句教学样例。

## 项目结构

| 目录 | 内容 |
|---|---|
| `src/main/java/` | 抽取引擎、词典读取、评测程序和 JDK 本地演示服务，共 11 个 Java 文件 |
| `src/tomcat/java/` | Servlet、展示服务和 JavaBean，共 5 个 Java 文件 |
| `docs/` | 需求分析报告与 AI 使用日志、逐文件代码讲解、分工验收资料 |

## 编译与部署

核心源码使用 Java 17，可以用 JDK 单独编译。运行评测或本地演示服务需要原工程中的词典、药品资料库及对应语料。Tomcat 版本还需要 `src/tomcat/webapp/` 下的 JSP、前端资源和部署描述符，以及 Servlet 与 JSTL 依赖。此次归档所依据的源码压缩包只包含上述 16 个 Java 文件，运行和部署资源需从原工程补齐。
