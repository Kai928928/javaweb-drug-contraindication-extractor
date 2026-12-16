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

### 教学版快速运行

从仓库根目录在 PowerShell 7 执行下列命令。需将 JDK 的 `java` 和 `javac` 加入 PATH。推荐使用 JDK 17。

```powershell
./scripts/verify.ps1 -Mode Demo
./scripts/verify.ps1 -Mode Serve
```

`Demo` 编译内核、启动临时本地服务、核对查询与抽取后运行六句评测，最后输出报告路径。`Serve` 启动教学页面，默认地址为 <http://127.0.0.1:8099/>，按 Ctrl+C 停止。可输入虚构药品别名“甲片”查询，或粘贴 `fixtures/demo/data/demo/fixture.txt` 的内容进行抽取。

页面、API 响应标头和评测报告均标注教学数据 `fixture-v1`。教学语料集中复现已知问题。当前基线为 TP=3、FP=4、FN=1，其中三句储存要求误报，全角数字用例错配。空白或损坏的金标准会报错。每次成功评测在 `results/eval-*/` 留下独立结果，缺乏定义的指标显示 `N/A`。用 `EvalMain <工程目录> --negatives` 可以对全负样本做误报专项检查。

### 使用原工程资源

`./scripts/verify.ps1 -Mode Core` 仅编译内核。`./scripts/verify.ps1 -Mode Full -DataRoot <原工程目录>` 使用指定目录下的 `data/` 验证完整数据。恢复 JSP 与部署资源后，用 `./scripts/verify.ps1 -Mode Tomcat -TomcatHome <Tomcat安装目录>` 检查页面文件并编译 Servlet。

核心源码使用 Java 17，可以用 JDK 单独编译。运行评测或本地演示服务需要原工程中的词典、药品资料库及对应语料。Tomcat 版本还需要 `src/tomcat/webapp/` 下的 JSP、前端资源和部署描述符，以及 Servlet 与 JSTL 依赖。此次归档所依据的源码压缩包只包含上述 16 个 Java 文件，运行和部署资源需从原工程补齐。
