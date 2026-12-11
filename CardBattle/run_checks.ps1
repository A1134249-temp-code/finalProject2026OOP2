# 編譯專案並執行自動化檢查。
#
# 用法（在專案根目錄）：
#   powershell -ExecutionPolicy Bypass -File .\run_checks.ps1              編譯 + 13 個檢查依序執行
#   powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Quick       只跑不需要 GUI 的 11 個檢查（改完程式碼時快速確認）
#   powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Parallel    最多 4 個檢查同時執行，全部結束後再彙整
#   powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Verbose     傳 -v 給每個檢查，印出每一項 PASS
#   （參數可以合併，例如 -Quick -Parallel）
#
# 輸出：
#   終端機每個檢查一行「DataCheck             272/272  2.0s」，最後一行 ALL PASSED 或 FAILED: n。
#   test_logs\<檢查名稱>.txt / .err.txt   各檢查的標準輸出 / 標準錯誤
#   test_logs\summary.txt                每個檢查的通過數、時間、結束碼，失敗時附上失敗的項目；最後一行同終端機
#
# 怎麼判斷通過：以每個程序的結束碼為準。檢查有任何失敗都以非 0 結束（未捕捉的例外，JVM 也會以 1 結束）；
# 單一檢查超過 10 分鐘視為卡住並強制結束。腳本本身的結束碼 0 = 全部通過、1 = 有失敗。
#
# 平行執行是安全的：所有檢查都使用暫存資料夾與系統分配的埠號，resources\ 與 server_data\ 只讀不寫。
# 本檔存成 UTF-8（含 BOM），Windows PowerShell 5.1 才不會把中文註解當成 ANSI 讀錯。
param(
    [switch]$Quick,
    [switch]$Parallel,
    [switch]$Verbose
)
$ErrorActionPreference = "Stop"
$TimeoutMs = 600000
$MaxParallel = 4

# 刪不掉通常是上一次被中斷的檢查程序還開著檔案；直接說明原因並停止，不要帶著舊的輸出繼續跑
foreach ($dir in @("out", "test_logs")) {
    if (Test-Path $dir) {
        try {
            Remove-Item -Recurse -Force $dir -ErrorAction Stop
        } catch {
            Write-Host "無法刪除 $dir：可能還有上一次沒結束的 java 程序在使用其中的檔案，請先結束那些程序再執行。"
            Write-Host "（$($_.Exception.Message)）"
            exit 1
        }
    }
}
New-Item -ItemType Directory test_logs | Out-Null
$summary = New-Object System.Collections.Generic.List[string]
$failed = 0
$started = New-Object System.Collections.Generic.List[object]    # 啟動過的所有程序，腳本結束時確保都已結束

# 啟動一個程序（輸出寫到 test_logs\<name>.txt），回傳追蹤用的物件
function Start-Logged([string]$exe, [string[]]$arguments, [string]$name) {
    $p = Start-Process $exe -NoNewWindow -PassThru -ArgumentList $arguments `
        -RedirectStandardOutput "test_logs\$name.txt" -RedirectStandardError "test_logs\$name.err.txt"
    $null = $p.Handle          # 先取得 Handle：-NoNewWindow -PassThru 時不這樣做，結束後 ExitCode 會是空的
    $script:started.Add($p)
    return [pscustomobject]@{ Name = $name; Proc = $p; Watch = [System.Diagnostics.Stopwatch]::StartNew(); Code = $null; Seconds = 0.0 }
}

# 強制結束程序和它的子程序。PATH 上的 java.exe 可能是 Oracle 的啟動器（javapath），真正的 JVM 是它的子程序，
# 只 Kill() 啟動器會留下 JVM 繼續佔用 test_logs。程序可能剛好已經結束，所以失敗不視為錯誤。
function Stop-Tree($proc) {
    if (-not $proc.HasExited) {
        try { & taskkill.exe /T /F /PID $proc.Id *> $null } catch { }
    }
}

# 等程序結束（或逾時強制結束），填入結束碼與耗時
function Complete-Logged($job, [int]$waitMs) {
    if (-not $job.Proc.WaitForExit($waitMs)) {
        Stop-Tree $job.Proc
        $null = $job.Proc.WaitForExit(10000)
        $job.Code = "TIMEOUT"
    } else {
        $job.Code = $job.Proc.ExitCode
    }
    $job.Watch.Stop()
    $job.Seconds = $job.Watch.Elapsed.TotalSeconds
}

# 讀取檢查最後印出的「名稱：通過數/總數 …」，回傳「通過數/總數」
function Get-Counts([string]$name) {
    $m = Select-String -Encoding UTF8 -Path "test_logs\$name.txt" -Pattern "(\d+)/(\d+)" | Select-Object -Last 1
    if ($m) { return $m.Matches[0].Value } else { return "-/-" }
}

function Report($job) {
    $counts = Get-Counts $job.Name
    $line = "{0,-22}{1,9}  {2:N1}s" -f $job.Name, $counts, $job.Seconds
    if ($job.Code -ne 0) {
        $line += "  exit=$($job.Code)"
        $script:failed++
    }
    Write-Host $line
    $summary.Add($line)
    if ($job.Code -ne 0) {
        # 附上失敗的項目與例外，方便直接看 summary 就知道哪裡壞了
        Select-String -Encoding UTF8 -Path "test_logs\$($job.Name).txt","test_logs\$($job.Name).err.txt" `
            -Pattern "^\s*FAIL\s|Exception in thread|Caused by:|^\s+at [\w.$]+\(" |
            ForEach-Object { $summary.Add("    " + $_.Line) }
    }
}

# 編譯：javac 的 @檔案 中，引號內的反斜線會被當成跳脫字元，所以路徑一律換成正斜線
$files = Get-ChildItem -Recurse -Filter *.java src | ForEach-Object { '"' + ($_.FullName -replace '\\','/') + '"' }
# 用 .NET 寫成「無 BOM 的 UTF-8」：PowerShell 5.1 的 -Encoding UTF8 會加 BOM，javac 會把 BOM 當成第一個檔名的一部分。
# （.NET 的相對路徑不是以 PowerShell 目前位置為準，所以用 $PWD 組成絕對路徑）
[System.IO.File]::WriteAllLines((Join-Path $PWD 'test_logs\sources.txt'), [string[]]$files)
# 用 try/finally 包住：檢查中途出錯或按 Ctrl+C 時，還在跑的 java 程序也會被結束，不會留下來鎖住 test_logs
try {
    $build = Start-Logged "javac" @('-J-Dstdout.encoding=UTF-8','-J-Dstderr.encoding=UTF-8','-encoding','UTF-8','-d','out','@test_logs\sources.txt') "build"
    Complete-Logged $build $TimeoutMs
    if ($build.Code -ne 0) {
        $summary.Add("build: exit=$($build.Code) (compile failed, see test_logs\build.err.txt)")
        Write-Host $summary[0]
        $failed++
    } else {
        $checks = @("EffectCheck","RulesCheck","ClashLogParserCheck","DataCheck","GuiFlowCheck","AppFlowCheck","NetCheck",
                    "DeterminismCheck","DependencyCheck","ReplayCheck","ProgressionCheck","SyncCheck","ServerAdminCheck")
        if ($Quick) {
            $checks = @($checks | Where-Object { $_ -ne "GuiFlowCheck" -and $_ -ne "AppFlowCheck" })
        }
        $javaArgs = @('-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Djava.awt.headless=true','-cp','out')
        $extra = @()
        if ($Verbose) { $extra = @('-v') }

        if ($Parallel) {
            # 最慢的放前面，平行時總時間取決於它
            $queue = New-Object System.Collections.Generic.Queue[string]
            foreach ($c in @($checks | Sort-Object { if ($_ -eq "GuiFlowCheck") { 0 } elseif ($_ -eq "ReplayCheck") { 1 } else { 2 } })) {
                $queue.Enqueue($c)
            }
            $running = New-Object System.Collections.Generic.List[object]
            $done = New-Object System.Collections.Generic.List[object]
            while ($queue.Count -gt 0 -or $running.Count -gt 0) {
                while ($queue.Count -gt 0 -and $running.Count -lt $MaxParallel) {
                    $c = $queue.Dequeue()
                    $running.Add((Start-Logged "java" ($javaArgs + @("check.$c") + $extra) $c))
                }
                Start-Sleep -Milliseconds 200
                foreach ($job in $running.ToArray()) {   # PowerShell 5.1 對 List[object] 用 @() 會丟 ArgumentException
                    if ($job.Proc.HasExited -or $job.Watch.ElapsedMilliseconds -gt $TimeoutMs) {
                        # 已結束的程序給 WaitForExit 時間收尾（會立即返回），只有逾時的才用 0 走強制結束
                        $wait = 0
                        if ($job.Proc.HasExited) { $wait = 10000 }
                        Complete-Logged $job $wait
                        $running.Remove($job) | Out-Null
                        $done.Add($job)
                    }
                }
            }
            # 依固定順序彙整，輸出才好比對
            foreach ($c in $checks) {
                Report ($done | Where-Object { $_.Name -eq $c } | Select-Object -First 1)
            }
        } else {
            foreach ($c in $checks) {
                $job = Start-Logged "java" ($javaArgs + @("check.$c") + $extra) $c
                Complete-Logged $job $TimeoutMs
                Report $job
            }
        }
    }
} finally {
    foreach ($p in $started.ToArray()) {
        Stop-Tree $p
    }
}

if ($failed -eq 0) { $summary.Add("ALL PASSED") } else { $summary.Add("FAILED: $failed") }
$summary | Out-File -Encoding utf8 test_logs\summary.txt
Write-Host $summary[$summary.Count - 1]
exit ([int]($failed -ne 0))
