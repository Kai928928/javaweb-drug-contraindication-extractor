param(
    [ValidateSet('Core', 'Demo', 'Serve', 'Full', 'Tomcat')]
    [string]$Mode = 'Demo',
    [string]$DataRoot,
    [string]$TomcatHome,
    [ValidateRange(1, 65535)]
    [int]$Port = 8099
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$fixture = Join-Path $project 'fixtures/demo'
$version = 'fixture-v1'
$core = Join-Path $project 'src/main/java'
$lexicons = @('drug', 'population', 'disease', 'period', 'comedication', 'level')
$runtimeFiles = @($lexicons | ForEach-Object { "data/lexicon/$_.tsv" }) +
    @('data/pharmacy/drug_info.tsv')

function Assert-Files([string]$Root, [string[]]$Paths, [string]$Stage) {
    foreach ($relative in $Paths) {
        $path = Join-Path $Root $relative
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "[$Stage] 缺少文件 $path 。请使用原工程资源，教学检查可运行 -Mode Demo。"
        }
    }
}

function Invoke-Java([string[]]$JavaArgs, [string]$Stage) {
    & $java.Source @JavaArgs
    if ($LASTEXITCODE -ne 0) { throw "[$Stage] Java 退出码 $LASTEXITCODE。" }
}

function Invoke-DemoSmoke {
    $config = [Diagnostics.ProcessStartInfo]::new($java.Source)
    $config.UseShellExecute = $false
    $config.RedirectStandardOutput = $true
    $config.StandardOutputEncoding = [Text.Encoding]::UTF8
    foreach ($arg in ($vm + @('edu.dsh.ci.DevServer', $runDir, '0'))) {
        $config.ArgumentList.Add($arg)
    }
    $server = [Diagnostics.Process]::Start($config)
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.UseProxy = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds(5)
    try {
        $startup = $server.StandardOutput.ReadLineAsync()
        if (-not $startup.Wait(15000) -or $startup.Result -notmatch 'http://127\.0\.0\.1:(\d+)/') {
            throw '[Demo] JDK 服务未启动，请检查 Java 的错误输出和端口。'
        }
        $base = 'http://127.0.0.1:' + $Matches[1]
        $homeResponse = $client.GetAsync("$base/").GetAwaiter().GetResult()
        if (-not $homeResponse.IsSuccessStatusCode -or
            -not $homeResponse.Content.ReadAsStringAsync().GetAwaiter().GetResult().Contains($version)) {
            throw '[Demo] 首页未显示教学数据版本。'
        }
        $alias = [uri]::EscapeDataString('甲片')
        $report = $client.GetAsync("$base/api/drug?q=$alias").GetAwaiter().GetResult()
        if (-not $report.IsSuccessStatusCode -or ($report.Headers.GetValues('X-Data-Version') -join '') -ne $version) {
            throw '[Demo] 别名查询或教学版本响应标头异常。'
        }
        $lookup = $report.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if ($lookup.count -ne 1 -or $lookup.items[0].name -ne '甲药') {
            throw '[Demo] 别名“甲片”应唯一命中“甲药”。'
        }

        $example = '孕妇禁用，儿童慎用'
        $encoded = [uri]::EscapeDataString($example)
        $body = [Net.Http.StringContent]::new("drug=$([uri]::EscapeDataString('甲药'))&text=$encoded",
            [Text.Encoding]::UTF8, 'application/x-www-form-urlencoded')
        $response = $client.PostAsync("$base/api/extract", $body).GetAwaiter().GetResult()
        if (-not $response.IsSuccessStatusCode -or ($response.Headers.GetValues('X-Data-Version') -join '') -ne $version) {
            throw '[Demo] 抽取请求失败或缺少教学版本。'
        }
        $result = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if ($result.count -ne 2 -or $result.entries[0].population[0] -ne '孕妇' -or
            $result.entries[0].level -ne '禁用' -or $result.entries[1].population[0] -ne '儿童' -or
            $result.entries[1].level -ne '慎用' -or @($result.entries | Where-Object { $_.drug -ne '甲药' }).Count) {
            throw '[Demo] 两条抽取结果的主体、等级或人群不符。'
        }
        $resultPage = $client.PostAsync("$base/extract", $body).GetAwaiter().GetResult()
        $resultHtml = $resultPage.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        if (-not $resultPage.IsSuccessStatusCode -or -not $resultHtml.Contains('结构化条目') -or
            -not $resultHtml.Contains('儿童')) {
            throw '[Demo] 表单结果页未显示条目。'
        }
        $sample = [uri]::EscapeDataString('甲药慎用。儿童禁用。')
        $autoBody = [Net.Http.StringContent]::new("text=$sample", [Text.Encoding]::UTF8,
            'application/x-www-form-urlencoded')
        $autoResponse = $client.PostAsync("$base/api/extract", $autoBody).GetAwaiter().GetResult()
        $autoResult = $autoResponse.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if (-not $autoResponse.IsSuccessStatusCode -or $autoResult.count -ne 2 -or
            $autoResult.entries[0].drug -ne '甲药' -or $autoResult.entries[1].drug -ne '未指明药品' -or
            $autoResult.evidenceSource -ne 'input' -or $autoResult.profileSource -ne 'demo') {
            throw '[Demo] 自动抽取的药品归属或证据来源不符。'
        }
        $manualBody = [Net.Http.StringContent]::new("mode=extract&drug=$([uri]::EscapeDataString('甲药'))&text=$sample",
            [Text.Encoding]::UTF8, 'application/x-www-form-urlencoded')
        $manualPage = $client.PostAsync("$base/extract", $manualBody).GetAwaiter().GetResult()
        $manualHtml = $manualPage.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        if (-not $manualPage.IsSuccessStatusCode -or $manualHtml.Contains('未指明药品') -or
            -not $manualHtml.Contains('用户提交文本')) {
            throw '[Demo] 表单未采用手填的药品主体或未标出证据来源。'
        }
        Write-Output "[$version] 首页、别名、抽取 API 与表单均通过。"
    } finally {
        $client.Dispose()
        if (-not $server.HasExited) {
            $server.Kill()
            $server.WaitForExit()
        }
        $server.Dispose()
    }
}

try {
    $java = Get-Command java -CommandType Application
    $javac = Get-Command javac -CommandType Application
    if ($Mode -eq 'Full') {
        if (-not $DataRoot) { $DataRoot = $project }
        $DataRoot = (Resolve-Path -LiteralPath $DataRoot).Path
        if ($DataRoot -eq (Resolve-Path -LiteralPath $fixture).Path) {
            throw '[Full] 教学数据请选择 -Mode Demo。'
        }
        Assert-Files $DataRoot ($runtimeFiles + 'data/gold.txt') 'Full'
    }
    if ($Mode -eq 'Tomcat') {
        Assert-Files $project @('src/tomcat/webapp/index.jsp',
            'src/tomcat/webapp/WEB-INF/result.jsp', 'src/tomcat/webapp/WEB-INF/web.xml') 'Tomcat'
        if (-not $TomcatHome) { throw '[Tomcat] 请用 -TomcatHome 指定 Tomcat 9 安装目录。' }
        Assert-Files $TomcatHome @('lib/servlet-api.jar', 'bin/bootstrap.jar') 'Tomcat'
    }

    $runDir = Join-Path ([IO.Path]::GetTempPath()) ('javaweb-check-' + [guid]::NewGuid().ToString('N'))
    $classes = Join-Path $runDir 'classes'
    [IO.Directory]::CreateDirectory($classes) | Out-Null
    $sourceFiles = @(Get-ChildItem -LiteralPath $core -Recurse -Filter '*.java' -File |
        Sort-Object FullName | ForEach-Object { $_.FullName })
    if ($sourceFiles.Count -eq 0) { throw "[$Mode] 未在 $core 找到 Java 源码。" }
    $compilerArgs = @('--release', '17', '-encoding', 'UTF-8', '-d', $classes)
    if ($Mode -eq 'Tomcat') {
        $compilerArgs += @('-classpath', (Join-Path $TomcatHome 'lib/servlet-api.jar'))
        $sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $project 'src/tomcat/java') -Recurse -Filter '*.java' -File |
            Sort-Object FullName | ForEach-Object { $_.FullName })
    }
    & $javac.Source @compilerArgs @sourceFiles
    if ($LASTEXITCODE -ne 0) { throw "[$Mode] Java 17 目标编译失败，退出码 $LASTEXITCODE。" }
    Write-Output "[$Mode] 编译通过，$($sourceFiles.Count) 个 Java 源文件。"
    if ($Mode -in @('Core', 'Tomcat')) { return }

    $vm = @('-Dfile.encoding=UTF-8', '-Dsun.stdout.encoding=UTF-8', '-Duser.language=en', '-Duser.country=US', '-cp', $classes)
    if ($Mode -in @('Demo', 'Serve')) {
        Assert-Files $fixture ($runtimeFiles + 'data/gold.txt') $Mode
        Copy-Item -LiteralPath (Join-Path $fixture 'data') -Destination $runDir -Recurse
        $vm = @("-Dci.fixtureVersion=$version") + $vm
        if ($Mode -eq 'Serve') {
            Invoke-Java ($vm + @('edu.dsh.ci.DevServer', $runDir, [string]$Port)) 'Serve'
            return
        }
        Invoke-DemoSmoke
        $checks = @('ResourceValidationCheck', 'EvaluationValidationCheck', 'AnalysisServiceCheck' | ForEach-Object {
            Join-Path $project "src/test/java/edu/dsh/ci/$_.java"
        })
        $viewChecks = @('ViewService', 'DrugView', 'EntryView' | ForEach-Object {
            Join-Path $project "src/tomcat/java/edu/dsh/ci/web/$_.java"
        })
        & $javac.Source @compilerArgs -classpath $classes @checks @viewChecks
        if ($LASTEXITCODE -ne 0) { throw '[Demo] 回归检查编译失败。' }
        Invoke-Java ($vm + @('edu.dsh.ci.ResourceValidationCheck', $runDir)) 'Demo' | Out-Null
        Write-Output '[Demo] 资源校验用例通过。'
        Invoke-Java ($vm + @('edu.dsh.ci.EvaluationValidationCheck', $runDir)) 'Demo' | Out-Null
        Write-Output '[Demo] 评测输入、指标及报告隔离用例通过。'
        Invoke-Java ($vm + @('edu.dsh.ci.AnalysisServiceCheck', $runDir)) 'Demo' | Out-Null
        Write-Output '[Demo] 共享分析、药品归属、证据来源与 Web 适配用例通过。'
    } else {
        Copy-Item -LiteralPath (Join-Path $DataRoot 'data') -Destination $runDir -Recurse
    }
    Invoke-Java ($vm + @('edu.dsh.ci.EvalMain', $runDir)) $Mode | Out-Null
    $report = Get-ChildItem -LiteralPath (Join-Path $runDir 'results') -Recurse -Filter 'eval.txt' -File |
        Select-Object -First 1
    if (-not $report) { throw "[$Mode] 未生成评测报告。" }
    $entryMetric = Select-String -LiteralPath $report.FullName -SimpleMatch '条目级（含对象）' -Encoding UTF8
    if (-not $entryMetric) { throw "[$Mode] 缺少条目级指标。" }
    if ($Mode -eq 'Demo') {
        $summary = Select-String -LiteralPath $report.FullName -SimpleMatch '6 句（正样本 3 句 / 负样本 3 句），金标准条目 4 条' -Encoding UTF8
        $dataset = Select-String -LiteralPath $report.FullName -SimpleMatch "教学数据 $version" -Encoding UTF8
        if (-not $summary -or -not $dataset) { throw '[Demo] 样本数量或教学报告版本不符。' }
    }
    Write-Output $entryMetric.Line
    Write-Output $report.FullName
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}
