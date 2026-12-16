# 16 个 Java 源文件 + 6 个页面配置逐个代码解释（验收照着讲）

> **先说清口径**：项目里真正的 Java 源文件是 **16 个**，加上 **6 个页面/配置文件**正好是 **22 个**——你看到的"22"就是这么来的。本文把 22 个全部收录，每个都拆到代码行，一个不落。
>
> 代码引用格式 `文件名:行号`，均可在项目里逐行核对。讲解话术可以直接照着念。

---

## 文件总清单（先背这张表）

**内核层 `src/main/java/edu/dsh/ci/`（11 个，纯算法，不认识网页）**

| # | 文件 | 一句话职责 |
|---|------|-----------|
| 1 | `Model.java` | 定义数据结构：一条禁忌结果长什么样 |
| 2 | `Norm.java` | 文本归一化 + 分句 + 句内分句 |
| 3 | `Lexicon.java` | 加载词典，非重叠最长匹配 |
| 4 | `Extractor.java` | **核心引擎**：等级定位、三层槽位、药名回退、对象派生 |
| 5 | `Render.java` | 把证据区间渲染成高亮标记 |
| 6 | `DrugInfo.java` | 加载/检索 647 药资料库 |
| 7 | `Json.java` | 手写极简 JSON 序列化 |
| 8 | `EvalMain.java` | 金标准评测 + 消融实验 |
| 9 | `DemoMain.java` | 批量演示，生成 demo.md |
| 10 | `PerfMain.java` | 性能实测，生成 perf.txt |
| 11 | `DevServer.java` | 零依赖本地演示服务（备选入口） |

**Web 层 `src/tomcat/java/edu/dsh/ci/web/`（5 个，Tomcat/Servlet）**

| # | 文件 | 一句话职责 | MVC 角色 |
|---|------|-----------|---------|
| 12 | `ViewService.java` | 判"查资料 or 抽取"，包成 JavaBean | Service 业务层 |
| 13 | `ExtractServlet.java` | 表单 → 调 Service → 转发 result.jsp | Controller |
| 14 | `ApiServlet.java` | AJAX → 调 Service → 返回 JSON | Controller |
| 15 | `EntryView.java` | 条目 JavaBean，预算等级色/高亮 | JavaBean（M） |
| 16 | `DrugView.java` | 药品资料 JavaBean | JavaBean（M） |

**页面与配置 `src/tomcat/webapp/`（6 个，JSP/CSS/JS/XML/jar）**

| # | 文件 | 一句话职责 |
|---|------|-----------|
| 17 | `index.jsp` | 主页：Vue 单输入框 + AJAX 异步查抽 |
| 18 | `WEB-INF/result.jsp` | 结果页：EL + JSTL 渲染，零脚本片段 |
| 19 | `css/app.css` | 渐变横幅、卡片、等级色标、响应式 |
| 20 | `js/vue.min.js` | 本地 Vue 2.7（离线可用） |
| 21 | `WEB-INF/web.xml` | 注册两个 Servlet、启动加载、欢迎页 |
| 22 | `WEB-INF/lib/jstl-1.2.jar` | JSTL 标签库依赖 |

---

# 第一部分：内核层 11 个

## 1. `Model.java` —— 数据模型（全项目的"契约"）

**职责**：定义整个系统交换数据的结构。别的文件都用它传数据，所以先讲它。

**三个核心定义**：

| 定义 | 位置 | 说明 |
|------|------|------|
| `record Span(kind, term, start, end)` | :11 | 证据片段在句中的字符区间，用于高亮 |
| `record Config(useLexicon, usePatterns, useDocSubject)` | :19 | 消融实验开关；`FULL` 全开 |
| `record Entry(...)` | :35 | 一条结构化禁忌，12 个字段 |

**关键代码**（:35-58）——一条结果长什么样：
```java
public record Entry(
        String drug, String level, String target,
        List<String> population, List<String> disease,
        List<String> period, List<String> comedication,
        boolean conditional, String evidence, String sentence, List<Span> spans) {
    public String key() { ...含 target... }               // 评测用：完整匹配
    public String keyWithoutTarget() { ...不含 target... } // 评测用：避免循环论证
}
```
`key()`（:49）把 8 个字段用不可见分隔符 `\u0001` 拼成一个字符串，用来做精确匹配；`keyWithoutTarget()`（:55）故意不含"对象"字段——因为对象是从条件派生出来的，单独算一遍才不算自己证明自己。

**Config 的妙用**（:22-28）：`withoutPatterns()`、`withoutLexicon()` 返回关掉某个开关的新配置，消融实验就靠这两个方法。

> **现场讲**："这是数据模型。我把语义框架写成了 `Entry` 这个 record——药品、等级、对象、四个条件槽位、条件性、证据、区间，全项目都用它传数据。两个 key 是评测用的，防止对象字段循环论证。"

---

## 2. `Norm.java` —— 文本预处理（分句）

**职责**：把一大段说明书切成算法能一句句处理的文本。四个静态方法。

| 方法 | 位置 | 作用 |
|------|------|------|
| `normalize(s)` | :12 | 全角括号/【】/全角空格 → 半角，压缩空白 |
| `sentences(text)` | :34 | 按 `。！？；;` 和【】小标题切句 |
| `clauses(s)` | :70 | 句内按逗号切分句，返回 `[start,end)` 区间 |
| `clauseAt(cls, offset)` | :84 | 给定字符位置，找它落在哪个分句 |

**关键代码 1**（:39-49）——【禁忌】小标题单独成句：
```java
if (c == '[') { flush(out, cur); cur.append(c); continue; }  // 遇[先结算前面，自己起一句
if (c == ']') { cur.append(c); flush(out, cur); continue; }  // 遇]立刻结算
```
这样【禁忌】不会粘到后面的正文上，等级词和小标题不会混在一起。

**关键代码 2**（:70-81）——刻意不切顿号：
```java
if (c == '，' || c == ',') { out.add(new int[]{start, i}); start = i + 1; }
```
只认逗号，不认顿号。因为"肝、肾功能不全"是一个完整条件，用顿号切开就错了。

> **现场讲**："预处理做三件事：全角转半角、按句号分号切句、句内按逗号切小句。特意不切顿号——'肝、肾功能不全'是一个整体。"

---

## 3. `Lexicon.java` —— 词典与非重叠最长匹配

**职责**：加载 `规范名|别名1,别名2` 格式的 TSV，在文本里找出所有命中的术语。

| 方法 | 位置 | 作用 |
|------|------|------|
| `Term` record | :21 | 一次命中：canonical 规范名 + surface 原文 + 起止位置 |
| `add(canonical, surface)` | :26 | 建立"检索词→规范名"映射 |
| `build()` | :33 | 检索词按长度**降序**排序 |
| `load(path)` | :43 | 读 TSV，跳过 `#` 注释行 |
| `findAll(text)` | :60 | **非重叠最长匹配** |

**关键代码**（:60-82）——本类最值得讲的算法：
```java
for (String s : surfaces) {                    // surfaces 已按长度降序
    int from = 0;
    while (from <= text.length() - s.length()) {
        int i = text.indexOf(s, from);
        if (i < 0) break;
        raw.add(new Term(canonicalOf.get(s), s, i, i + s.length()));
        from = i + 1;
    }
}
raw.sort(起点升序, 终点降序);                    // :71
int cursor = 0;                                // 游标：已占用到哪
for (Term t : raw) {
    if (t.start() >= cursor) { out.add(t); cursor = t.end(); }  // 起点没被占才收
}
```
**为什么这样**："孕妇及哺乳期妇女"里包含"妇女"。如果短词先匹配，长词就被切碎。所以长词降序 + cursor 跳过已占用区间，让长词先占位，短词自然被挡掉。

> **现场讲**："这是词典匹配的核心算法。长词降序、命中按起点排序、游标从头扫，起点落在已占用区间里的跳过。这样长词先占位，短词不会切碎长词。"

---

## 4. `Extractor.java` —— 核心引擎（最重要，讲最久）

**职责**：整条抽取流水线都在这。分块讲。

### (1) 字段与正则常量（:25-58）
五个词典对象（`drugs/populations/diseases/periods/comedications`）+ 等级触发词映射。一批预编译正则：
- `P_FRAME_OBJ`（:35）合用框架 `与 X 合用/同服/联用`
- `P_ALCOHOL`（:38）饮酒，`酒精(?!中毒)` 用否定预查排除"酒精中毒"这个疾病
- `P_STOP_DAYS`（:39）停药后 N 天内
- `P_PERIOD_FRAME`（:40）用药/治疗期间
- `P_ZHE`（:42）通用"X 者"结构

还有几个字符串数组：`STOP_PREFIX`（:45，剥离"用于/服用/对/患有"等功能词）、`CONSEQUENCE`（:52，"致/引起/导致/加重"等后果谓词）、`INHERENT_COMED`（:55，本身就代表同服物的词如酒精、西柚汁）。

### (2) 构造函数（:60-82）——等级正则长词优先
```java
terms.sort(Comparator.comparingInt(String::length).reversed()); // 长词先
levelRe = Pattern.compile(拼接后的正则);                          // 编译一次
```
避免"不宜使用"被切成"不宜"；正则构造时编译一次，每次抽取复用。

### (3) `Claim` 与 `Slots`（:100-123）——内部类
`Claim(start,end,slot,value,how)` 记录一次槽位命中（位置+槽位名+值+来源方式）。`Slots` 是四个槽位列表 + 区间列表的容器，`put()`（:113）按槽位名把命中放进对应列表并去重，同时记一个 Span 供高亮。

### (4) `extractDocument()` / `extract()`（:126 / :135）——主流程
`extractDocument` 先 `Norm.sentences()` 切句，逐句调 `extract()`。`extract()` 主流程（:135-182）：
```
归一化 → 分句 → 找等级 → 每个等级一个上下文 → fillSlots → pickDrug
       → deriveTarget → 组装 Entry（含证据区间回标）
```
**多等级上下文隔离**（:148-163）——一句两个等级时不串：
```java
boolean multi = levels.size() > 1;
if (multi) {
    int[] c = Norm.clauseAt(cls, lv[0]);     // 该等级所在分句
    String cand = s.substring(c[0], c[1]).strip();
    if (!cand.isEmpty() && !fillSlots(cand, cfg).isEmpty()) {
        ctx = cand; ctxStart = c[0] + lead;   // 用分句做上下文
    }
}
```
"孕妇禁用，儿童慎用"——如果整句做上下文，"孕妇"会串到"慎用"那条。所以多等级时每个等级优先只在自己所在的逗号分句里找条件，分句没线索才回退整句。

### (5) `frameObjects()`（:189-218）——合用框架
定位"与 X 合用"里的 X，**取框架内最靠右的术语**（紧贴"合用"的才是组合对象）。候选同时来自合并用药词典和药品词典——"辛伐他汀"没登录合用词典但登录了药品词典，照样能识别。

### (6) `fillSlots()`（:229-292）——全项目技术核心，三层槽位消解
```java
List<Claim> anchored = new ArrayList<>();  // 第一层：合用框架/饮酒/停药N天/期间/期妇女
List<Claim> dict     = new ArrayList<>();  // 第二层：疾病/人群/时段/合用词典
List<Claim> generic  = new ArrayList<>();  // 第三层：X 者结构

for (List<Claim> tier : List.of(anchored, dict, generic)) {
    for (Claim c : sortClaims(tier)) {
        if (overlaps(placed, c)) continue;   // 与高优先级重叠 → 丢弃
        placed.add(c);
    }
}
```
（:282-291）三层按精度排序，高优先级先占位，低优先级一旦重叠就丢弃。细节：
- 第一层（:236-247）：合用框架、`饮酒`、停药 N 天内、`用药期间`。
- 第二层（:249-272）：词典命中，疾病词先过 `isConsequence()` 消歧；合并用药词典的词必须在合用框架里、或是"酒精"这类固有同服物，才收——避免孤立药名被当成合用对象。
- 第三层（:274-280）：`X 者/患者` 结构兜底，用 `cleanCondition()` 清洗。

> **为什么分三层**："单一方法都不行——规则精确但覆盖窄，词典覆盖广但有边界问题，通用模式能兜底但不精确。按精度分三层，最可信的先占位，重叠就丢弃，兼顾精度和覆盖。"

### (7) `isConsequence()`（:309-315）——结果/条件消歧
```java
String pre = ctx.substring(Math.max(0, start - 3), start);
for (String g : CONSEQUENCE) { if (pre.endsWith(g)) return true; }  // 致/引起/导致...
```
"螺内酯与氯化钾合用易致高钾血症"——高钾血症是合用导致的**后果**，不是禁忌条件。检查疾病词前 3 个字符有没有"致/导致/引起"这类谓词，有就剔除。这是领域洞察，加分点。

### (8) `cleanCondition()`（:318-328）——X 者结构清洗
从后往前剥 `STOP_PREFIX`（用于、服用、对、患有、伴有…），把"对青霉素过敏"清成"青霉素过敏"。结果少于 2 字就返回 null 丢弃。

### (9) `pickDrug()` / `scanDrug()`（:330-344）——药名四级回退
```java
String best = scanDrug(ctx, frames);                     // 1. 本句（排除合用对象）
if (best == null) best = scanDrug(sentence, frameObjects(sentence)); // 2. 整句
if (best != null) return best;
if (cfg.useDocSubject() && docDrug != null ...) return docDrug;      // 3. 文档主体
return "未指明药品";                                       // 4. 兜底
```
`scanDrug`（:338）遍历词典命中的药名，用 `frames` 排除"与 X 合用"里的 X，避免把合用药当成主体药。

### (10) `deriveTarget()`（:347-356）——对象派生
优先级固定：`疾病 > 人群 > 合并用药 > 时段 > 全体用药人群`。`isPersonNoun()`（:358）判断是否人名词（妇/女/童/儿/人/者/员），决定要不要补"人群"后缀。

### (11) `canonicalDrug()`（:93-97）——规范名归一
"阿司匹林肠溶片" → 词典规范名"阿司匹林"。用词表 `findAll` 取第一条的规范名。

> **现场讲**（验收重头戏）："核心引擎做六件事：分句→找等级→填条件槽位→认药名→派生对象→回标证据。重点讲两个：一是 `fillSlots` 的三层消解，规则/词典/通用模式按精度分层、重叠丢弃；二是 `isConsequence` 把'高钾血症'这类后果排除在条件之外。老师只细问一个类，一定是这个。"

---

## 5. `Render.java` —— 证据高亮

**职责**：按抽取时记录的字符区间，把原文中的等级词、条件词套上标记。

| 方法 | 位置 | 作用 |
|------|------|------|
| `mark(...)` | :15 | 单条高亮：按区间套标记 |
| `markMerged(...)` | :36 | 多条条目的区间合并，同一位置只标一次 |
| `docName(text)` | :50 | 正则从"通用名称：X"提取文档主体药 |

**关键代码**（:17-32）：
```java
l.removeIf(s -> s.start() < 0 || s.end() > sentence.length() ...); // 过滤非法区间
l.sort(起点升序, 终点降序);                          // 排序
int cur = 0;
for (Model.Span s : l) {
    if (s.start() < cur) continue;                   // 重叠跳过
    sb.append(sentence, cur, s.start());             // append 未标记的原文
    boolean isLevel = s.kind().startsWith("level");  // 等级 vs 条件用不同颜色
    sb.append(isLevel ? levelOpen : slotOpen)
      .append(sentence, s.start(), s.end())          // 标记区间内的原文
      .append(isLevel ? levelClose : slotClose);
    cur = s.end();
}
```
`markMerged()`（:38-46）先用 `LinkedHashMap` 按 `起点:终点:类型` 去重，再调 `mark()`——多条条目命中同一处时只标一次。

> **现场讲**："抽取时每个 Span 记了字符区间，渲染时排序、重叠跳过、逐段套标记。等级黄底、条件蓝底，每条结果能逐字对回原文，人工可核对——这是规则引擎比黑盒模型强的地方。"

---

## 6. `DrugInfo.java` —— 药品资料库

**职责**：加载 647 药的 TSV，提供三级检索。页面"只输药名查资料"走的就是它。

| 方法 | 位置 | 作用 |
|------|------|------|
| `Info` record | :22 | 一条药品资料，10 个字段对应 TSV 表头 |
| `load(file)` | :47 | 读 TSV，跳过表头，存入 `Map` |
| `get(name)` | :68 | 按规范名精确取 |
| `search(keyword, limit)` | :76 | 三级检索 |
| `categories()` / `all()` | :108 / :118 | 供页面筛选 |

**关键代码**（:76-105）——三级检索：
```java
// 1) 规范名 / 别名精确命中（:81）
if (i.name().equals(q) || i.aliasList().contains(q)) out.add(i);
// 2) 名称 / 别名包含（:88）
if (i.name().contains(q) || i.aliasList().stream().anyMatch(a -> a.contains(q))) out.add(i);
// 3) 分类 / 剂型包含（:96）
if (i.category().contains(q) || i.form().contains(q)) out.add(i);
```
每级都检查 `out.size() >= limit` 就提前返回。数据严谨性写在类注释（:12-18）：药名别名来自词典，分类剂型是教学级推断，禁忌要点只来自真实语料，不编造。

> **现场讲**："资料库把 TSV 读进内存，检索分三级：精确命中、包含匹配、分类匹配。目前用文件当存储，换成数据库只要替换这一个类的实现，接口不变。"

---

## 7. `Json.java` —— 手写 JSON 序列化（零依赖）

**职责**：把结果拼成 JSON 字符串。为了保持零第三方依赖，自己写了一个最小实现。

| 方法 | 位置 | 作用 |
|------|------|------|
| `escape(s)` | :10 | 字符转义：`"` `\` `\n` `\r` `\t`，控制字符转 `\uXXXX` |
| `q(s)` | :29 | 加引号 |
| `arr(v)` | :33 | 字符串数组 → JSON 数组 |
| `entries(list)` | :42 | 条目列表 → JSON 数组 |

**关键代码**（:13-25）——转义用 switch 表达式：
```java
switch (c) {
    case '"'  -> sb.append("\\\"");
    case '\\' -> sb.append("\\\\");
    case '\n' -> sb.append("\\n");
    default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                 else sb.append(c); }
}
```
`entries()`（:42-71）手工拼出条目的 12 个字段，其中 spans 再嵌套一层循环。功能等价于 Jackson 的最小子集。

> **现场讲**："这是手写的 JSON 工具，为了不引入第三方库。就是字符串转义和拼接，功能等价 Jackson 的最小子集。"（注意：`ApiServlet` 里另有一个自有 `q()`，功能相同；内核这个 `Json` 主要给 `DevServer` 用。）

---

## 8. `EvalMain.java` —— 评测与消融

**职责**：在自建金标准上算 P/R/F1，做消融实验和错误分析。证明方法有效不能靠嘴说。

| 成员 | 位置 | 作用 |
|------|------|------|
| `Case` record | :25 | 一条标注：id/文档药/句子/条目 |
| `Counter`（p/r/f1） | :27-55 | P/R/F1 计算，微平均累加 |
| `main()` | :60 | 组织输出：消融、分层指标、错误分析、字段明细 |
| `evaluate()` | :162 | 跑一遍模型，填四个口径 |
| `msAdd()` | :189 | 多重集合比较，累加 TP/FP/FN |
| `readGold()` | :306 | 解析 `data/gold.txt`（`###`/`S:`/`D:`/`E:`） |

**关键代码 1**（:83-87）——消融配置：
```java
runs.put("完整模型", Model.Config.FULL);
runs.put("消融A：去结构模式", Model.Config.FULL.withoutPatterns());
runs.put("消融B：去术语词典", Model.Config.FULL.withoutLexicon());
runs.put("消融C：去文档主体回退", new Model.Config(true, true, false));
```
三个开关一关，就是一组对照实验。

**关键代码 2**（:189-205）——多重集合 TP/FP/FN：
```java
for (Map.Entry<String,Integer> e : p.entrySet()) {   // 预测里的每个 key
    int gv = g.getOrDefault(e.getKey(), 0);
    tp += Math.min(gv, e.getValue());                // 交集 = TP
    fp += Math.max(0, e.getValue() - gv);            // 多的 = FP
}
for (Map.Entry<String,Integer> e : g.entrySet()) {
    fn += Math.max(0, e.getValue() - p.getOrDefault(e.getKey(),0)); // 少的 = FN
}
```
`Counter.f1()`（:46）用 `2PR/(P+R)`。输出写到 `results/eval.txt` 和 `eval.csv`。

> **现场讲**："我用 `Config` 三个开关做消融：完整模型 F1=0.9872，去掉任一块都掉 0.25 以上，证明词典、模式、回退链缺一不可。四个口径含句级触发、条目级含/不含对象、字段级，真实数据在 results/eval.txt。"

---

## 9. `DemoMain.java` —— 批量演示

**职责**：对 `data/demo/*.txt` 的说明书批量抽取，生成带卡片和高亮的 `results/demo.md`。

**主流程**（`main()`:15-115）：
```java
Extractor ex = new Extractor(root.resolve("data/lexicon"));   // 加载词典
List<Path> files = ... Files.list(data/demo).filter(.txt)...;  // 列出语料
for (Path f : files) {
    String raw = Files.readString(f, UTF_8);
    String docName = ex.canonicalDrug(Render.docName(raw));    // 主体药
    List<Model.Entry> entries = ex.extractDocument(raw, docName, Config.FULL); // 抽取
    // 拼 Markdown：原文 → 结构化表格 → 原文高亮 → 逐条卡片
}
Files.writeString(results/demo.md, ...);                       // 写出
```
统计变量（:29-36）：`total/nAbs/nCond` 和 `slotDist`（四类槽位命中分布），在 :73-79 累加，末尾输出统计（:101-108）。

> **现场讲**："演示工具，读 data/demo 下的说明书，跑抽取，生成 results/demo.md——有条目表格、原文高亮和逐条卡片，方便直观展示。"

---

## 10. `PerfMain.java` —— 性能实测

**职责**：为需求分析报告提供**实测**性能指标，不是拍脑袋估的。

**主流程**（`main()`:17-117）六项测量：
1. **词典加载**（:29-33）：`System.nanoTime()` 前后打点。
2. **预热**（:39-43）：跑 20 轮，消除 JIT 冷启动影响。
3. **单句耗时/吞吐**（:46-60）：200 轮 × 全部句子，算 μs/句和句/秒。
4. **全量评测耗时**（:63-66）：跑一次 `EvalMain.evaluate`。
5. **示例文档吞吐**（:69-90）：500 轮抽取，算 ms/份。
6. **堆内存**（:93-98）：`System.gc()` 后用 `Runtime` 算已用 MB。

末尾（:101-109）统计术语数、金标准句数，写出 `results/perf.txt`。

> **现场讲**："这是性能基准，测的是真实数字——词典加载、单句耗时、吞吐、堆内存，输出到 results/perf.txt。需求分析报告里的性能指标就是跑这个程序得到的。"

---

## 11. `DevServer.java` —— 零依赖本地演示服务（备选入口）

**职责**：用 JDK 内置的 `com.sun.net.httpserver` 起的本地服务，不依赖 Tomcat。答辩主推 Tomcat 版，这个是"没装 Tomcat 也能演示"的备选。

**关键结构**：
- `main()`（:26-41）：加载词典和资料库，`HttpServer.create` 后注册 5 个路径：`/extract`、`/api/extract`、`/drug`、`/api/drug`、`/`（首页）。
- `handleIndex()`（:53-65）：统一入口——空输入出空页，纯药名走 `renderDrugDetail`（查资料），否则走 `renderExtract`（抽取）。
- `isPureDrugName()`（:72-76）：和 Web 层 `ViewService` 完全一样的判定（短、无标点、库内命中）。
- `renderExtract()`（:141-199）：抽取 + 带出资料卡 + 高亮 + 逐条卡片。
- `renderDrugDetail()`（:240-292）：资料库查询，**以条件禁忌为核心**——有真实语料就现场跑抽取并标来源分级（real/gold/demo），demo 类加免责声明（:281-284）。
- `page()` / `drugPage()`（:298 / :346）：用 Java 文本块 `"""` 内嵌 HTML/CSS，`%TEXT%`/`%BODY%` 占位符替换。
- `h()`（:455）：HTML 转义，防 XSS。

> **现场讲**："这是备选入口，用 JDK 内置 HTTP 服务，不依赖 Tomcat，和 Tomcat 版共用同一套内核。答辩我用 Tomcat 版，这个作为无需部署的快速演示。"

---

# 第二部分：Web 层 5 个

## 12. `ViewService.java` —— 业务中枢（Web 层最重要）

**职责**：控制器和内核之间的桥梁。判"查资料 or 抽取"，把内核结果包成 JavaBean。两个 Servlet 都调它，业务逻辑只写一份。

| 方法 | 位置 | 作用 |
|------|------|------|
| `isPureDrugName(text)` | :27 | 短 + 无标点 + 库内命中 → 纯药名 |
| `queryDrugs(keyword)` | :36 | 查资料：资料库 → DrugView 列表 |
| `extractText(text)` | :48 | 抽取：识别药 + 抽取 + 带资料 + 高亮行 |
| `buildDrugView(...)` | :83 | 资料 + 现场抽取 → DrugView，设来源分级/免责 |
| `toEntryViews()` | :117 | `Model.Entry` → `EntryView` |

**关键代码 1**（:27-33）——查抽合一判定：
```java
if (t.length() > 24) return false;                          // 太长 → 文本
if (t.matches(".*[。！？；;，,、\\n].*")) return false;      // 有句读 → 文本
return !pharmacy.search(t, 1).isEmpty();                    // 库里能查到 → 纯药名
```

**关键代码 2**（:92-101）——资料来源三级标注：
```java
if (src.contains("真实说明书语料"))      { real }
else if (src.contains("自建金标准语料")) { gold }
else                                   { demo + 免责声明 }
```

> **现场讲**："这是 Service 层，干两件关键事：一是判断你输的是纯药名还是说明书，决定查资料还是抽取；二是把内核结果包成 JavaBean。两个 Servlet 都调它，业务逻辑只有一份。抽取时先从'通用名称'或结果首条拿药名，回查资料库一并展示。"

---

## 13. `ExtractServlet.java` —— 控制器（传统 MVC 路径）

**职责**：接收表单提交，调 Service，把结果转发给结果页。体现课堂学的 Servlet 转发。

| 方法 | 位置 | 作用 |
|------|------|------|
| `init()` | :32 | 从 `web.xml` 的 context-param 读路径，加载词典与资料库，建 Service |
| `doGet()` | :51 | 主逻辑：判模式 → 调 Service → 存 request 域 → forward |
| `doPost()` | :80 | 直接调 `doGet()` |

**关键代码**（:63-76）：
```java
if (service.isPureDrugName(text)) { mode = "query"; drugs = service.queryDrugs(text); }
else                              { mode = "extract"; drugs = List.of(service.extractText(text)); }
req.setAttribute("drugs", drugs);                                    // 存 request 域
req.getRequestDispatcher("/WEB-INF/result.jsp").forward(req, resp);  // 转发
```
`init()` 里 `getServletContext().getRealPath("/WEB-INF/lexicon")` 定位部署后的词典文件——这就是"部署时文件放到 WEB-INF 下"的原因。

> **现场讲**："Servlet 只做三件事：读参数、调 Service、把结果放进 request 域转发给 JSP。它不碰算法——这就是 MVC 里控制器的边界。"

---

## 14. `ApiServlet.java` —— 控制器（AJAX 路径）

**职责**：接收主页的 AJAX 请求，调 Service，返回 JSON。主页 Vue 异步查询走这个接口。

| 方法 | 位置 | 作用 |
|------|------|------|
| `init()` | :32 | 同样加载词典和资料库，建 Service（和 ExtractServlet 用同一个类） |
| `doGet()` | :49 | 判模式、调 Service、拼 JSON |
| `appendDrug()` | :81 | 把一个 DrugView 拼成 JSON 对象 |
| `q()` | :115 | 手写字符串转义（引号/反斜杠/换行） |

**关键代码**（:60-69）：
```java
String mode = service.isPureDrugName(text) ? "query" : "extract";
List<DrugView> drugs = mode.equals("query") ? service.queryDrugs(text)
                                            : List.of(service.extractText(text));
sb.append("{\"mode\":\"").append(mode).append("\",\"drugs\":[");
for (...) appendDrug(sb, drugs.get(i));
```
响应设 `application/json; charset=UTF-8`（:73-75），写回输出流。

> **现场讲**："这个 Servlet 和 ExtractServlet 用同一个 ViewService，只是输出格式不同——一个 forward 到 JSP，一个写 JSON。JSON 是我手写的，没引入 Jackson，保持零依赖。"

---

## 15. `EntryView.java` —— 条目 JavaBean（为什么 record 还要包一层）

**职责**：把内核的 `Model.Entry`（record）包成标准 JavaBean，并**预计算**展示字段。

**关键代码**（:32-45）——构造函数里预算：
```java
public EntryView(Model.Entry e) {
    this.drug = e.drug();
    this.level = e.level();
    this.levelClass = "禁用".equals(level) ? "lv-jin"
                    : ("忌用".equals(level) ? "lv-ji" : "lv-shen");   // 等级色
    this.conditional = e.conditional() ? "条件禁忌" : "无条件(绝对)";
    this.evidenceHtml = Render.mark(e.sentence(), e.spans(),
            "<mark class='lv'>", "</mark>", "<mark class='sl'>", "</mark>");  // 高亮 HTML
}
```
`getSlotsText()`（:85-93）把四个槽位拼成一行文字，避免 JSP 里写脚本片段。其余是标准 getter/setter（:51-82）。

**为什么包一层**（高频追问）：
1. 内核用 Java 17 `record`，但 EL 表达式对 record 访问支持有限，包成"私有字段 + getter/setter"的标准 JavaBean 才能用 `${e.drug}`；
2. 顺便把等级色、高亮 HTML、槽位文字提前算好，JSP 里不用写 Java 代码。

> **现场讲**："这是 JavaBean。内核用 record，但 EL 访问受限，我包一层标准 JavaBean，顺便把等级色、高亮 HTML、槽位文字都预先算好，JSP 里就不用写 Java 代码了。"

---

## 16. `DrugView.java` —— 药品资料 JavaBean

**职责**：承载"药品维度"的完整数据对象——资料卡 + 禁忌条目列表 + 高亮行 + 来源分级。

**结构**（:10-56）：纯字段 + getter/setter，没有业务逻辑。
- 资料字段：`name/aliases/category/form/otcHint`
- 来源字段：`source`（原文）、`sourceBasis`（展示用语）、`sourceClass`（real/gold/demo 决定标签颜色）、`disclaimer`（免责声明）
- 列表字段：`entries`（`List<EntryView>`）、`highlightedLines`（高亮行）

它是 `ViewService.buildDrugView()` 的产物，也是两个 Servlet 往 request 域里放、JSP/Vue 读取的对象。

> **现场讲**："这是药品资料的 JavaBean，一个药的资料、它的禁忌条目、高亮原文、来源分级都装在这里。它是纯数据载体，页面直接遍历显示——体现 JSP + JavaBean 的分工。"

---

# 第三部分：页面与配置 6 个（这就是你说的"页面配置"）

**职责**：这三个部分合起来构成 Web 应用的"视图层 + 配置"——`index.jsp` 是 Vue 异步主页，`result.jsp` 是传统 MVC 结果页，CSS 负责好看，`vue.min.js`/`jstl-1.2.jar` 是本地依赖，`web.xml` 把一切串起来。

## 17. `index.jsp` —— 主页（Vue + AJAX 单页）

**职责**：整个系统的入口。一个输入框，输药名查资料、粘贴说明书抽取，都走同一个 `/api` 接口。

**结构分两块**：HTML 模板（:1-155）+ Vue 脚本（:157-213）。

**关键代码 1**（:41-52）——输入区与按钮：
```jsp
<textarea v-model="text" @keydown.ctrl.enter="run" ...></textarea>
<button class="btn primary" @click="run" :disabled="loading">...{{ loading ? '处理中…' : '查询 / 抽取' }}</button>
<button class="btn ghost" @click="demo('氯雷他定')">示例：氯雷他定</button>
```
`v-model="text"` 双向绑定输入框；`@click="run"` 绑定查询方法；`:disabled="loading"` 加载中禁用按钮防重复提交；`@keydown.ctrl.enter` 快捷键。

**关键代码 2**（:66-146）——结果渲染：
```jsp
<section class="card drug-card" v-for="(d, idx) in result.drugs" :key="d.name + idx">
  <span class="src-badge" :class="d.sourceClass">{{ d.sourceBasis }}</span>   <%-- 来源分级标签 --%>
  <tr v-for="(e, i) in d.entries">...{{ e.level }}...{{ e.population }}...</tr>  <%-- 条目表格 --%>
  <p v-for="(line, i) in d.highlightedLines" v-html="line"></p>             <%-- 原文高亮 --%>
  <span class="evidence" v-html="e.evidenceHtml"></span>                     <%-- 证据高亮 --%>
```
`v-for` 遍历药品卡片和条目；`v-html` 渲染后端生成的 `<mark>` 高亮 HTML；`:class="d.sourceClass"` 让来源标签按 real/gold/demo 变色。

**关键代码 3**（:180-198）——`run()` 方法（AJAX 核心）：
```js
var ctx = '${pageContext.request.contextPath}';
var xhr = new XMLHttpRequest();
xhr.open('GET', ctx + '/api?text=' + encodeURIComponent(this.text.trim()), true);
xhr.onreadystatechange = function () {
    if (xhr.readyState === 4) {
        self.loading = false;
        if (xhr.status === 200) {
            try { self.result = JSON.parse(xhr.responseText); }   // 解析后端 JSON
            catch (e) { self.error = '解析结果失败：' + e.message; }
        }
    }
};
xhr.send();
```
`encodeURIComponent` 对中文做 URL 编码；`readyState===4 && status===200` 才算成功；`JSON.parse` 把响应转成对象存进 `result`，触发视图更新。

**其他要点**：`computed.totalEntries`（:169-177）统计条目数；`mounted()`（:200-211）页面加载时请求 `/api?text=` 拿资料库数量显示；`demoText`（:167）内置示例说明书。

> **现场讲**："主页用 Vue 做交互，v-model 绑定输入框，点按钮发 AJAX 到 /api，拿到 JSON 后用 v-for 渲染卡片、v-html 显示高亮。一个输入框覆盖查资料和抽取两种需求——这就是'查抽合一'的前端。"

---

## 18. `WEB-INF/result.jsp` —— 结果页（EL + JSTL，零脚本片段）

**职责**：传统 MVC 路径的视图。`ExtractServlet` 转发过来后，用它渲染。全程 EL 表达式 + JSTL 标签，**不写一行 Java 脚本片段**。

**关键代码 1**（:1-2）——引入 JSTL：
```jsp
<%@ taglib prefix="c" uri="http://java.sun.com/jsp/jstl/core" %>
```
这就是要用 `jstl-1.2.jar` 的原因——`c:` 前缀的标签靠它。

**关键代码 2**（:19-26）——遍历药品：
```jsp
<c:forEach var="d" items="${drugs}" varStatus="ds">
    <section class="card drug-card">
        <div class="drug-name">
            <c:if test="${ds.index + 1 < ds.count}"><span class="idx">${ds.index + 1}</span></c:if>
            ${d.name}
        </div>
```
`<c:forEach>` 遍历 Servlet 放进 request 域的 `drugs` 列表；`${d.name}` 是 EL 表达式访问 JavaBean 属性；`varStatus` 拿索引。

**关键代码 3**（:44-108）——分支与嵌套遍历：
```jsp
<c:choose>
    <c:when test="${empty d.entries}">未抽取到结构化禁忌条目。</c:when>
    <c:otherwise>
        <c:forEach var="e" items="${d.entries}" varStatus="es">
            <tr><td>${e.drug}</td><td><span class="level ${e.levelClass}">${e.level}</span></td>...</tr>
        </c:forEach>
    </c:otherwise>
</c:choose>
```
`<c:choose>/<c:when>/<c:otherwise>` 相当于 if-else，判空；内层 `<c:forEach>` 遍历条目；`${e.levelClass}` 取预算好的等级色类名。

**和 index.jsp 的对照**（验收加分点）：同一个结果，主页用 Vue 的 `v-for` 渲染，结果页用 JSTL 的 `<c:forEach>` 渲染——**视图层不同，但后端 Service 是同一份**。这就是"两条路径"+ MVC 分层的体现。

> **现场讲**："结果页是另一条路径的视图，全程用 `${}` 和 `<c:forEach>` 渲染，不写一行 Java 代码，体现 JSP+EL+JSTL 的传统用法。和主页的 Vue 版对照，正好展示两种视图技术。"

---

## 19. `css/app.css` —— 样式表（214 行）

**职责**：把页面从白底黑字做成卡片式、带渐变横幅和等级色标的现代界面，并支持响应式。

**关键结构**（按行号）：
- **主题变量**（:1-16 的 `:root`）：`--primary` 蓝、`--red`、`--orange`、`--green`、`--muted` 等，全页统一配色，改一处全局生效。
- **顶部横幅**（:30-53）：`.hero` 渐变背景 + `::after/::before` 装饰圆形；`.hero h1 .accent`（:65）标题高亮色。
- **卡片布局**（:78-99）：`.card` 白底圆角阴影；`.wrap`（:76）`margin:-56px` 让内容区上移叠在横幅上，是常见的视觉技巧。
- **等级色标**（:180-183）——和后端 `EntryView.levelClass` 对应：
  ```css
  .level.lv-jin  { background:#fee2e2; color:var(--red); }     /* 禁用 红 */
  .level.lv-ji   { background:#ffedd5; color:var(--orange); }  /* 忌用 橙 */
  .level.lv-shen { background:#dbeafe; color:var(--primary-dark); } /* 慎用 蓝 */
  ```
- **证据高亮**（:190-191）：`mark.lv` 黄底（等级词）、`mark.sl` 蓝底（条件词），和 `Render.mark()` 生成的 class 一致。
- **来源分级标签**（:160-163）：`.src-badge.real/gold/demo` 三种颜色，对应资料来源三级。
- **响应式**（:195）：`.entries` 用 `grid-template-columns: repeat(auto-fill, minmax(300px, 1fr))` 自动换行。
- **加载动画**（:140-147）：`.spinner` + `@keyframes spin` 旋转，配合按钮 loading 状态。

> **现场讲**："样式表把页面做成卡片式布局，禁用红、忌用橙、慎用蓝的等级色标——这些 class 名是后端 JavaBean 预算好的，前后端通过 class 名约定对接。"

---

## 20. `js/vue.min.js` —— Vue 2.7 本地库

**职责**：Vue 框架的压缩版（第三方库，无需逐行讲）。放在本地而不是引 CDN，保证**离线也能演示**——验收现场没网也不怕。

> **现场讲**："用本地 Vue 文件，避免联网依赖，保证离线演示可用。"

---

## 21. `WEB-INF/web.xml` —— Servlet 配置（部署描述符）

**职责**：Web 应用的"总开关"，告诉 Tomcat 有哪些 Servlet、怎么映射 URL、启动时要做什么。

**关键代码 1**（:11-18）——上下文参数：
```xml
<context-param>
    <param-name>lexiconDir</param-name>
    <param-value></param-value>   <!-- 留空 → 用 WEB-INF 下默认位置 -->
</context-param>
```
两个 Servlet 的 `init()` 读这两个参数；留空时走 `getRealPath("/WEB-INF/lexicon")` 默认路径——这就是部署时词典必须放进 WEB-INF 的原因。

**关键代码 2**（:21-40）——注册两个 Servlet：
```xml
<servlet>
    <servlet-name>extract</servlet-name>
    <servlet-class>edu.dsh.ci.web.ExtractServlet</servlet-class>
    <load-on-startup>1</load-on-startup>   <!-- 容器启动时就加载 -->
</servlet>
<servlet-mapping>
    <servlet-name>extract</servlet-name>
    <url-pattern>/extract</url-pattern>
</servlet-mapping>
<!-- api 同理，映射到 /api，load-on-startup=2 -->
```
`load-on-startup` 让 Tomcat 启动时就实例化 Servlet、执行 `init()` 加载词典和资料库到内存——**第一次查询才不会慢**。

**关键代码 3**（:42-48）——欢迎页与会话：
```xml
<welcome-file-list><welcome-file>index.jsp</welcome-file></welcome-file-list>
<session-config><session-timeout>30</session-timeout></session-config>
```
所以访问 `http://127.0.0.1:8080/ci/`（不带文件名）会自动打开 index.jsp。

> **现场讲**："这是 Servlet 配置，把 /extract 和 /api 分别映射到两个控制器，load-on-startup 让容器启动时就把词典加载进内存，欢迎页设为 index.jsp。"

---

## 22. `WEB-INF/lib/jstl-1.2.jar` —— JSTL 依赖

**职责**：JSTL 标签库的 jar 包，`result.jsp` 里的 `<c:forEach>`、`<c:if>`、`<c:choose>` 全靠它。放在 `WEB-INF/lib` 下，Tomcat 自动加载。编译和运行时都要有它。

> **现场讲**："JSTL 的 jar，结果页的 `<c:forEach>` 标签靠它；部署时放在 WEB-INF/lib，Tomcat 会自动加载。"

---

# 验收时怎么串起来讲（30 秒版本）

> "16 个 Java 文件分两层。**内核层 11 个**是纯算法：`Model` 定数据结构，`Norm` 分句，`Lexicon` 查词典（非重叠最长匹配），`Extractor` 是核心引擎（三层槽位消解 + 结果条件消歧），`Render` 做高亮，`DrugInfo` 是资料库，`Json/EvalMain/DemoMain/PerfMain/DevServer` 是序列化、评测、演示、性能、备选服务。**Web 层 5 个**是 MVC：`ViewService` 业务中枢判查抽，`ExtractServlet` 和 `ApiServlet` 两个控制器分别走 JSP 转发和 AJAX JSON，`EntryView/DrugView` 两个 JavaBean 把结果包给页面。
>
> 讲代码我按一条主线：输入框 → Servlet → Service → Extractor → Lexicon → Render → 页面。重点讲透 `Extractor.fillSlots()` 的三层消解和 `isConsequence()` 的消歧——这两个最能体现设计。"

---

# 高频追问 → 打开哪个文件

| 老师问 | 打开 | 指到 |
|--------|------|------|
| 条件怎么抽出来的 | Extractor.java | `fillSlots():229` 三层 |
| 长词被短词切碎 | Lexicon.java | `findAll():60` cursor |
| 一句两个等级串不串 | Extractor.java | `extract():148-163` |
| 把后果当条件 | Extractor.java | `isConsequence():309` |
| 句子里没药名 | Extractor.java | `pickDrug():330` 四级回退 |
| 怎么证明抽对了 | EvalMain.java + results/eval.txt | `evaluate():162` + 消融 |
| 对象字段重复计分 | Model.java | `key()/:49` 与 `keyWithoutTarget()/:55` |
| MVC 体现在哪 | Web 目录 | Servlet(C)→Service→Bean(M)→JSP(V) |
| 为什么要 JavaBean | EntryView.java | `:32` 包 record + 预计算 |
| 高亮怎么做 | Render.java | `mark():15` |
| 数据存哪 | DrugInfo.java | `search():76` + 来源分级 |
| 两条路径重复吗 | ViewService.java | 两 Servlet 共用同一 Service |
| 零依赖怎么做到的 | Json.java / ApiServlet.java | 手写转义 `q()` |
| 前端怎么发请求 | index.jsp | `run():180` 的 XMLHttpRequest |
| 高亮怎么显示到页面 | index.jsp / result.jsp | `v-html="line"` / `${line}` |
| 两个页面区别 | index.jsp vs result.jsp | Vue 异步 vs EL+JSTL 转发 |
| Servlet 怎么注册 | web.xml | `:21-40` 映射 /extract 和 /api |
| 为什么词典放 WEB-INF | web.xml + ExtractServlet.java | context-param + getRealPath |
| 为什么不用 CDN | js/vue.min.js | 本地库，离线可演示 |

---

> 配套：`验收代码讲解手册.md`（按算法重点组织）、`每个文件负责什么-验收先讲这个.md`（讲职责）、`项目原理详解.md`（逐步原理）、`答辩讲稿与验收指南.md`（讲稿与问答）。真实数据在 `results/eval.txt`（F1=0.9872）。
