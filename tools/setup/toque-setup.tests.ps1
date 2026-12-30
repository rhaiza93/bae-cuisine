# Tests of toque-setup.ps1 that need neither a robot nor adb nor SP Flash Tool.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup\toque-setup.tests.ps1
# Every test works in a temporary folder; the real work folders are never read or written.
$ErrorActionPreference = "Stop"
$SetupScript = Join-Path $PSScriptRoot "toque-setup.ps1"
$Root = Join-Path ([IO.Path]::GetTempPath()) ("toque-setup-tests-" + [Guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Force -Path $Root | Out-Null
$NoOther = Join-Path $Root "no-other"
$script:failures = 0
$script:count = 0

function Check([string]$name, [scriptblock]$test) {
    $script:count++
    try {
        $r = & $test
        if ($r -eq $false) { throw "assertion false" }
        Write-Host "ok   $name"
    } catch {
        $script:failures++
        Write-Host "FAIL $name : $($_.Exception.Message)"
    }
}

# Fake 16 MiB boot image: ANDROID! header, kernel load address, recognisable filler.
function New-FakeBoot([string]$path, [long]$kernelAddr = 2147516416,   # 0x80008000
    [byte]$fill = 1, [int]$size = 16777216) {
    $b = New-Object byte[] $size
    for ($i = 0; $i -lt $size; $i += 4096) { $b[$i] = $fill }
    [Text.Encoding]::ASCII.GetBytes("ANDROID!").CopyTo($b, 0)
    [BitConverter]::GetBytes([uint32]$kernelAddr).CopyTo($b, 12)
    New-Item -ItemType Directory -Force -Path (Split-Path $path) | Out-Null
    [IO.File]::WriteAllBytes($path, $b)
}

# Runs one step in a separate PowerShell (steps end with exit 0/2/3). Returns @{ Code; Out }.
function Invoke-Step([string]$step, [string]$work, [string[]]$extra = @()) {
    $out = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $SetupScript -Step $step -Work $work -OtherWorks $NoOther @extra 2>&1 | Out-String
    return @{ Code = $LASTEXITCODE; Out = $out }
}

function New-Work([string]$name) { $w = Join-Path $Root $name; New-Item -ItemType Directory -Force -Path $w | Out-Null; return $w }

# Same SHA-256 as the script, without loading it.
function Sha([string]$path) { (Get-FileHash -Algorithm SHA256 -Path $path).Hash.ToLowerInvariant() }

# Text of one function of a script, and nothing after it (parsed, not searched): an order test cannot be satisfied
# by a name that appears further down the file.
function Get-FunctionText([string]$path, [string]$name) {
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($path, [ref]$null, [ref]$null)
    $f = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $name }, $true)
    if (-not $f) { throw "no function $name in $path" }
    return $f.Extent.Text
}

# ----------------------------------------------------------------- pure functions (dot-sourced)
$W0 = New-Work "pure"
. $SetupScript -Work $W0 -OtherWorks $NoOther

Check "a correct Connect boot has no problem" {
    $p = Join-Path $W0 "ok.img"; New-FakeBoot $p
    $null -eq (Get-BootImageProblem $p "boot")
}
Check "wrong size is a problem" {
    $p = Join-Path $W0 "short.img"; New-FakeBoot $p -size 4096
    (Get-BootImageProblem $p "boot") -match "size"
}
Check "missing header is a problem" {
    $p = Join-Path $W0 "nohead.img"; [IO.File]::WriteAllBytes($p, (New-Object byte[] 16777216))
    (Get-BootImageProblem $p "boot") -match "ANDROID!"
}
Check "a boot loaded at 0x40080000 (Smart, MT8167) is refused" {
    $p = Join-Path $W0 "smart.img"; New-FakeBoot $p -kernelAddr 0x40080000
    (Get-BootImageProblem $p "boot") -match "Connect"
}
Check "a backup that contains TWRP is not an original" {
    $p = Join-Path $W0 "twrp-in-boot.img"; New-FakeBoot $p -fill 7
    $prefix = Join-Path $W0 "prefix.bin"
    $bytes = [IO.File]::ReadAllBytes($p); [IO.File]::WriteAllBytes($prefix, $bytes[0..(65536 - 1)])
    $Known.Twrp = @{ Sha = (Sha $prefix); Size = 65536 }
    (Get-OriginalProblem $p "boot-original.img") -match "TWRP"
}
Check "a backup equal to the Magisk boot is not an original" {
    $Known.Twrp = @{ Sha = "0" * 64; Size = 65536 }
    $p = Join-Path $W0 "magisk-boot.img"; New-FakeBoot $p -fill 9
    Set-State "boot-magisk-sha256" (Sha $p)
    (Get-OriginalProblem $p "boot-original.img") -match "Magisk"
}
Check "a recovery backup that already holds TWRP (earlier hack) is accepted" {
    $p = Join-Path $W0 "twrp-in-recovery.img"; New-FakeBoot $p -fill 7
    $prefix = Join-Path $W0 "prefix-r.bin"
    $bytes = [IO.File]::ReadAllBytes($p); [IO.File]::WriteAllBytes($prefix, $bytes[0..(65536 - 1)])
    $Known.Twrp = @{ Sha = (Sha $prefix); Size = 65536 }
    $null -eq (Get-OriginalProblem $p "recovery-original.img" -Recovery)
}
Check "platform: a Connect answers mt6580" { (Get-PlatformVerdict "mt6580`r`nmt6580") -eq "ok" }
Check "platform: an adb error is not taken for another robot" { (Get-PlatformVerdict "error: device offline") -eq "unknown" }
Check "platform: a Smart is another robot" { (Get-PlatformVerdict "mt8167`nmt8167") -eq "mt8167" }
Check "platform: a Connect and an adb error are not failures" {
    ($null -eq (Get-PlatformProblem "ok")) -and ($null -eq (Get-PlatformProblem "unknown"))
}
Check "platform: a Smart is refused and sent to the Smart documentation" {
    $p = Get-PlatformProblem "mt8167"
    $p -match "SKMS 1200" -and $p -match "INSTALLATION-SMART" -and $p -match "[Nn]othing was written"
}
Check "a Smart boot image is refused and sent to the Smart documentation" {
    $p = Join-Path $W0 "smart-pointer.img"; New-FakeBoot $p -kernelAddr 0x40080000
    (Get-BootImageProblem $p "boot") -match "INSTALLATION-SMART"
}
Check "state is written without leaving a temporary file" {
    Set-State "x" "y"
    ((Get-State)["x"] -eq "y") -and -not (Test-Path "$StateFile.tmp")
}
Check "adb: USB is preferred when the robot is seen twice (USB + Wi-Fi)" {
    $d = Select-AdbDevice "List of devices attached`r`n0123456789ABCDEF`tdevice`r`n192.168.1.10:5555`tdevice`r`n" ""
    $d.Serial -eq "0123456789ABCDEF" -and $d.State -eq "device"
}
Check "adb: -Ip 192.168.1.1 does not pick 192.168.1.10" {
    $d = Select-AdbDevice "List of devices attached`n192.168.1.10:5555`tdevice`n192.168.1.1:5555`tdevice`n" "192.168.1.1"
    $d.Serial -eq "192.168.1.1:5555"
}
Check "adb: two USB devices are ambiguous" {
    $d = Select-AdbDevice "List of devices attached`nAAAA`tdevice`nBBBB`tdevice`n" ""
    $d.Ambiguous
}
Check "adb: nothing connected" {
    $d = Select-AdbDevice "List of devices attached`n`n" ""
    $null -eq $d
}
Check "restore config writes only boot and recovery, from the backups" {
    $tool = Join-Path $W0 "SP_Flash_Tool\flash_tool.exe"; New-Item -ItemType Directory -Force -Path (Split-Path $tool) | Out-Null; Set-Content $tool "x"
    $cfg = Write-DownloadConfig "restore" "C:\b\boot-original.img" "C:\b\recovery-original.img"
    $x = Get-Content $cfg -Raw
    ($x -match 'index="8" enable="true">C:\\b\\boot-original\.img') -and ($x -match 'index="9" enable="true">C:\\b\\recovery-original\.img') -and
        (([regex]::Matches($x, 'enable="true"')).Count -eq 2) -and ($x -match "<download-only />")
}
Check "a work folder with & or < in its name gives a valid SP Flash Tool configuration, paths intact" {
    $odd = "C:\R&D <robot>\boot-original.img"
    $cfg = Write-DownloadConfig "odd" $odd "C:\b\recovery-original.img"
    $x = [xml](Get-Content $cfg -Raw)
    $rom = $x.'flashtool-config'.general.'rom-list'.rom | Where-Object { $_.index -eq "8" }
    $rom.'#text' -eq $odd
}
Check "SP Flash Tool: only a v5.1924 copy is accepted, and only the one in SP_Flash_Tool is used" {
    $q = Join-Path $W0 "quarantine-test\SP_Flash_Tool_v5.1924_Win"; New-Item -ItemType Directory -Force -Path $q | Out-Null
    Set-Content (Join-Path $q "flash_tool.exe") "fake tool"; Set-Content (Join-Path $q "MTK_AllInOne_DA.bin") "fake da"
    $saved = $Known.FlashTool.Sha, $Known.FlashDA.Sha
    $bad = Get-FlashToolProblem (Split-Path $q)
    $Known.FlashTool.Sha = Sha (Join-Path $q "flash_tool.exe"); $Known.FlashDA.Sha = Sha (Join-Path $q "MTK_AllInOne_DA.bin")
    $good = Get-FlashToolProblem (Split-Path $q)
    $Known.FlashTool.Sha, $Known.FlashDA.Sha = $saved
    # a copy elsewhere in the work folder (here the quarantine) is never the one run
    ($bad -match "flash_tool\.exe differs") -and ($null -eq $good) -and ((Get-FlashTool) -like (Join-Path $W0 "SP_Flash_Tool\*")) -and
        ($null -eq (Get-FlashToolProblem (Join-Path $W0 "nothing-here")) -eq $false)
}
Check "SP Flash Tool archive: extracted into a quarantine and moved into place only after the checks" {
    $body = Get-FunctionText $SetupScript "Get-SpFlashTool"
    $extract = $body.IndexOf('"-o$stage"')
    $check = $body.IndexOf('Get-FlashToolProblem $stage')
    $move = $body.IndexOf('Move-Item (Split-Path (Find-FlashToolExe $stage)) $dest')
    $extract -gt 0 -and $check -gt $extract -and $move -gt $check -and ($body -notmatch '"-o\$dest"')
}
# ------------------------------------- tools\restore-robot.ps1 (pure part, dot-sourced the same way)
. (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\restore-robot.ps1")

Check "restore: a Connect gets its own stock app" {
    (Get-StockPackage "SPM188A" "mt6580" "mt6580") -eq "de.silpion.mc2"
}
Check "restore: a Smart gets its own stock app, never the Connect's" {
    (Get-StockPackage "SPM288" "mt8167" "mt8167") -eq "com.tecpal.device.mc30"
}
Check "restore: a Smart recognised by its model alone is still a Smart" {
    (Get-StockPackage "SPM288" "" "") -eq "com.tecpal.device.mc30"
}
Check "restore: an ambiguous robot is refused, not guessed" {
    ($null -eq (Get-StockPackage "" "" "")) -and ($null -eq (Get-StockPackage "SPM288" "mt6580" "mt6580"))
}
Check "restore.sh refuses to run without a package, and never hardcodes one" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\restore.sh") -Raw
    ($sh -match 'P="\$1"') -and ($sh -match 'if \[ -z "\$P" \]') -and ($sh -notmatch '(?m)^P=[a-z]')
}
Check "restore: the Smart's stock home activity is the one seen on the robot, the Connect's is not invented" {
    ((Get-StockHomeActivity "com.tecpal.device.mc30") -eq "com.tecpal.device.activity.MainActivity") -and
        ((Get-StockHomeActivity "de.silpion.mc2") -eq "") -and ((Get-StockHomeActivity "") -eq "")
}
Check "restore.sh hands the home back BEFORE disabling Bae (a disabled home app = no home screen)" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\restore.sh") -Raw
    $set = $sh.IndexOf('cmd package set-home-activity "$TARGET"')
    $dis = $sh.IndexOf("pm disable app.toque")
    ($sh -match 'H="\$2"') -and $set -gt 0 -and $dis -gt 0 -and $set -lt $dis -and
        ($sh -match 'app\.toque\|app\.toque/\*\)')   # home still reading Bae: refuse, do not disable
}
Check "set-home.sh never makes Bae the home app without a fallback, and hardcodes no stock package" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    ($sh -match 'if \[ -z "\$F" \]') -and ($sh -notmatch "de\.silpion\.mc2") -and ($sh -notmatch "com\.tecpal")
}
Check "set-home.sh reads the home back instead of trusting a silent command" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    ($sh -match "resolve-activity --brief") -and ($sh -match '(?m)^\s*exit 2') -and
        ($sh -match "service\.d/bae-home\.sh")
}
Check "set-home.sh reads the home back after the revert too (no net = never silently left on Bae)" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    # the revert branch must re-read: two reads of the home, and the second one feeds R2
    ($sh -match 'R2=\$\(cmd package resolve-activity') -and ($sh -match '"\$F_PKG"\|"\$F_PKG"/\*\)') -and
        (([regex]::Matches($sh, 'resolve-activity --brief')).Count -ge 2)
}
Check "the net tells a slow Bae from a broken one (it asks Android who is on screen)" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    # Anchored on the dumpsys call itself, NOT on "mResumedActivity": that word also appears as the
    # GUARD_MARK constant at the top of the file, so a predicate using it stayed true even with the
    # whole on-screen check deleted.
    # Since the crash watch (BAE_HOME_V2, then V3) the hand-back lives in one function, give_back(), defined
    # before the check: the property is now on its CALLS. A missing token gives the home back only in
    # the else branch of the on-screen check; every other call is the crash limit, never a timeout.
    $net = $sh.Substring($sh.IndexOf('cat > "$GUARD_NEW" <<EOF'))
    $net = $net.Substring(0, $net.IndexOf("`nEOF`n") + 1)
    $handBack = [regex]::Matches($net, 'cmd package set-home-activity "\\\$FALLBACK"').Count
    $onScreen = $net -match '(?s)if \[ ! -f "\\\$ALIVE" \]; then\s*\n\s*if dumpsys activity activities [^\n]*\| grep mResumedActivity \| grep -q app\.toque; then\s*\n[^\n]*\n\s*else\s*\n\s*give_back "[^"\n]*"\s*\n\s*fi'
    $calls = @([regex]::Matches($net, '(?m)^.*\bgive_back "[^\n]*$') | ForEach-Object { $_.Value })
    $other = @($calls | Where-Object { $_ -notmatch '-ge \\\$LIMIT' })
    $handBack -eq 1 -and $onScreen -and $calls.Count -ge 3 -and $other.Count -eq 1 -and
        ($net.IndexOf("dumpsys activity activities") -lt $net.IndexOf($other[0]))
}
Check "the net switches adb over Wi-Fi on only with ro.adb.secure=1 (same rule as the wifi step)" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    $net = $sh.Substring($sh.IndexOf('cat > "$GUARD_NEW" <<EOF'))
    $sets = [regex]::Matches($net, 'setprop service\.adb\.tcp\.port 5555').Count
    $sets -eq 1 -and
        ($net -match '(?s)if \[ "\\\$\(getprop ro\.adb\.secure\)" = "1" \]; then\s*\n\s*setprop service\.adb\.tcp\.port 5555') -and
        ($net -notmatch 'persist\.adb\.tcp\.port')
}
Check "set-home.sh installs the net BEFORE it makes Bae the home app (a power cut must not leave Bae home with no net)" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\set-home.sh") -Raw
    # anchored on the net's own content (the heredoc that writes bae-home.sh) and on the write of the
    # home, so deleting either side makes this false
    $net = $sh.IndexOf('cat > "$GUARD_NEW" <<EOF')
    $set = $sh.IndexOf('cmd package set-home-activity "$T"')
    # written aside, synced, then renamed over the net (atomic, new inode), synced again, all before the home
    $mv = $sh.IndexOf('mv -f "$GUARD_NEW" "$GUARD"')
    $syncs = [regex]::Matches($sh.Substring(0, [Math]::Max($set, 0)), '(?m)^\s*sync\b').Count
    $net -gt 0 -and $set -gt 0 -and $net -lt $set -and $mv -gt $net -and $mv -lt $set -and $syncs -ge 2 -and
        ($sh -notmatch 'cat > "\$GUARD" <<')
}
Check "restore.sh keeps the net until the handover is confirmed" {
    $sh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\restore.sh") -Raw
    $set = $sh.IndexOf('cmd package set-home-activity "$TARGET"')
    $rm = $sh.IndexOf("rm -f /data/adb/service.d/bae-home.sh")
    # the net is removed only after the home was written and read back, never before
    $set -gt 0 -and $rm -gt $set -and
        ($sh -match '(?s)app\.toque\|app\.toque/\*\)(?:(?!rm -f /data/adb/service\.d).)*?exit 2')
}
Check "install-robot.ps1 takes the model functions from the shared helper, not from restore-robot.ps1" {
    $root = Split-Path (Split-Path $PSScriptRoot)
    $ps = Get-Content (Join-Path $root "tools\install-robot.ps1") -Raw
    ($ps -match 'robot-model\.ps1') -and ($ps -notmatch '\.\s*\(Join-Path[^\r\n]*restore-robot\.ps1')
}
Check "install-robot.ps1 forces native compilation after installing, before starting the app" {
    # Android 8.1 installs with compilation_filter=quicken, under which the robot's interpreter reads
    # text constants back as null (measured: Settings crashes under quicken, opens under speed, same APK).
    # Every adb install returns to the install-time filter, so the step belongs to every install.
    $ps = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\install-robot.ps1") -Raw
    $compile = $ps.IndexOf("cmd package compile -f -m speed app.toque")
    $install = $ps.IndexOf("Invoke-Adb install -r")
    $start = $ps.IndexOf("Invoke-Adb shell am start")
    # speed-profile leaves everything outside the profile quickened: it must not count as a success
    # Skipped below API 24: the Connect has neither the sub-command nor the fault, and must see no warning
    $gate = $ps.IndexOf('$sdk -ge 24')
    # No [int] cast on an adb read: Invoke-Adb merges stderr, and noise would make it throw under
    # ErrorActionPreference=Stop -- aborting after the APK is installed but before setup-root.sh.
    $compile -gt $install -and $start -gt $compile -and ($ps -match 'compilation_filter=speed\\\]') -and
        $gate -gt $install -and $gate -lt $compile -and ($ps -match 'dumpsys package app\.toque \| grep') -and
        ($ps -notmatch '\[int\]\(Invoke-Adb')
}
Check "dot-sourcing robot-model.ps1 leaves the caller's own adb alone (it is passed with -Adb)" {
    # Dot-sourcing runs in the caller's scope: a param() block or a top-level $adb in the helper
    # would silently replace the adb that toque-setup.ps1 hands to install-robot.ps1.
    $attendu = "C:\outil\a-moi\adb.exe"
    $adb = $attendu
    . (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot-model.ps1")
    ($adb -eq $attendu) -and ((Get-StockPackage "SPM288" "" "") -eq "com.tecpal.device.mc30")
}
Check "install-robot.ps1 and .sh clear /data/adb/bae-cert after a successful install, and check it" {
    # bae-root.sh refuses root to a certificate other than the recorded one: an APK the owner installs with another
    # key must not be locked out by a record left by the previous one. Bae records its own again at its next start.
    $repo = Split-Path (Split-Path $PSScriptRoot)
    $ps = Get-Content (Join-Path $repo "tools\install-robot.ps1") -Raw
    $sh = Get-Content (Join-Path $repo "tools\install-robot.sh") -Raw
    $psInstall = $ps.IndexOf("Invoke-Adb install -r"); $psClear = $ps.IndexOf("rm -f /data/adb/bae-cert && echo cleared")
    $shInstall = $sh.IndexOf('a install -r "$APK"'); $shClear = $sh.IndexOf("rm -f /data/adb/bae-cert && echo cleared")
    $psInstall -gt 0 -and $psClear -gt $psInstall -and ($ps -match '-notmatch "cleared"') -and
        $shInstall -gt 0 -and $shClear -gt $shInstall -and ($sh -match '\*cleared\*\) ;;')
}
Check "setup-root.sh fails (exit 1) when Magisk does not record Toque's policy (TOOL-N13)" {
    $s = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\robot\setup-root.sh") -Raw
    $s -match '(?s)if magisk --sqlite [^\n]*VALUES\(\$U,2,0,0,0\)"; then.*?else\s*\n\s*echo "ERROR:[^\n]*\n\s*exit 1'
}

# ------------------------------------- tools\install-robot.sh (Linux/macOS), kept level with install-robot.ps1
$InstallSh = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\install-robot.sh") -Raw
Check "install-robot.sh compiles to native code after installing and before starting the app" {
    $install = $InstallSh.IndexOf('a install -r "$APK"')
    $compile = $InstallSh.IndexOf("cmd package compile -f -m speed app.toque")
    $start = $InstallSh.IndexOf("a shell am start -n app.toque")
    $install -gt 0 -and $compile -gt $install -and $start -gt $compile -and
        ($InstallSh -match 'compilation_filter=speed\]') -and ($InstallSh -match '"\$SDK" -ge 24')
}
Check "install-robot.sh always targets one device (-s) and checks what the robot answers" {
    # every adb call on the robot goes through a() = adb -s SERIAL; only devices/connect use $ADB directly
    $bare = [regex]::Matches($InstallSh, '(?<!-v )"\$ADB" (?!-s |connect |devices)')
    $bare.Count -eq 0 -and ($InstallSh -match 'a\(\) \{ "\$ADB" -s "\$SERIAL"') -and
        ($InstallSh -match "toque-setup-root\.sh; echo exit=") -and ($InstallSh -match '\*exit=0\*')
}
Check "install-robot.sh says Connect-only for the external rooting script, and sends a Smart elsewhere" {
    ($InstallSh -match "Connect SKMC 1200 SEULEMENT") -and ($InstallSh -match "INSTALLATION-SMART")
}
$Sh = Get-Command sh -ErrorAction SilentlyContinue
if ($Sh) {
    Check "install-robot.sh recognises the robots like robot-model.ps1 (and refuses an ambiguous one)" {
        # through a script file: PowerShell 5.1 mangles quotes in the arguments of a native command
        $shPath = (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\install-robot.sh") -replace "\\", "/"
        $probe = Join-Path $Root "probe-model.sh"
        [IO.File]::WriteAllText($probe, ". '$shPath' test`necho `"[`$(stock_package SPM288 '' '')][`$(stock_package SPM188A mt6580 mt6580)][`$(stock_package '' '' '')][`$(stock_package SPM288 mt6580 mt6580)][`$(stock_home com.tecpal.device.mc30)]`"`n")
        $out = & $Sh.Source ($probe -replace "\\", "/") | Out-String
        $out.Trim() -eq "[com.tecpal.device.mc30][de.silpion.mc2][][][com.tecpal.device.activity.MainActivity]"
    }
} else { Write-Host "skip install-robot.sh model test: no sh on this PC" }

Check "SHA256SUMS: the line of the APK is found, another file's line is not taken" {
    $a = "a" * 64; $b = "B" * 64
    $sums = "$a  BaeCuisine-1.7.0.apk`n$b *BaeCuisine-Installeur.zip`n"
    ((Get-ShaFromSums $sums "BaeCuisine-1.7.0.apk") -eq $a) -and ((Get-ShaFromSums $sums "BaeCuisine-Installeur.zip") -eq ("b" * 64)) -and
        ($null -eq (Get-ShaFromSums $sums "BaeCuisine-1.7.apk")) -and ($null -eq (Get-ShaFromSums "" "x"))
}
Check "wifi: permanent adb over Wi-Fi only with ro.adb.secure=1 (a missing or 0 value is refused)" {
    ($null -eq (Get-AdbSecureProblem "1`r`n")) -and ((Get-AdbSecureProblem "0") -match "ro\.adb\.secure='0'") -and
        ((Get-AdbSecureProblem "") -match "refused") -and ((Get-AdbSecureProblem "error: device offline") -match "refused")
}
Check "wifi: ro.adb.secure is read before persist.adb.tcp.port is set" {
    $body = Get-FunctionText $SetupScript "Step-Wifi"
    $read = $body.IndexOf('Get-AdbSecureProblem (Adb shell "getprop ro.adb.secure")')
    $set = $body.IndexOf("setprop persist.adb.tcp.port 5555")
    $read -gt 0 -and $set -gt $read
}
# ------------------------------------- undo: nothing removed before the motor is given back (TOOL-N3, N4, N5)
Check "the uninstall cleanup removes Bae's silent-root script, its adbd watcher and its Magisk policy" {
    $c = Get-UninstallCleanup
    # it sits inside su -c '...' passed by PowerShell 5.1: no quote of either kind may appear in it
    ($c -notmatch "[`"']") -and ($c -match "rm -f [^;&]*service\.d/bae-root\.sh") -and ($c -match "service\.d/adbd-veilleur\.sh") -and
        ($c -match 'DELETE\\ FROM\\ policies\\ WHERE\\ uid=\$U') -and ($c -match "echo cleaned") -and
        ($c -match "rm -f [^;&]*/data/adb/bae-cert")
}
if ($Sh) {
    # Run for real by sh, with stat, magisk and rm replaced by shell functions: nothing touches this PC.
    function Invoke-Cleanup([int]$magiskCode, [string]$uid = "10099") {
        $probe = Join-Path $Root ("probe-cleanup-" + $magiskCode + ".sh")
        [IO.File]::WriteAllText($probe, "stat() { echo $uid; }`nmagisk() { echo magisk-called; return $magiskCode; }`nrm() { echo rm-called; }`n" + (Get-UninstallCleanup) + "`n")
        return (& $Sh.Source ($probe -replace "\\", "/") | Out-String)
    }
    Check "uninstall cleanup: Magisk refusing to delete the policy stops it, nothing removed, no 'cleaned'" {
        $out = Invoke-Cleanup 1
        $out -match "magisk-policy-kept" -and $out -notmatch "rm-called" -and $out -notmatch "cleaned"
    }
    Check "uninstall cleanup: policy deleted, then the scripts, then 'cleaned'; no uid skips Magisk" {
        $ok = Invoke-Cleanup 0
        $noUid = Invoke-Cleanup 1 ""
        $ok -match "(?s)magisk-called.*rm-called.*cleaned" -and $noUid -notmatch "magisk-called" -and $noUid -match "cleaned"
    }
} else { Write-Host "skip uninstall cleanup run: no sh on this PC" }
Check "restore (wizard) reads restore.sh's result before it removes Toque or writes anything" {
    $body = Get-FunctionText $SetupScript "Step-Restore"
    $run = $body.IndexOf("toque-restore.sh de.silpion.mc2; echo exit=")
    $check = $body.IndexOf('-notmatch "(?m)exit=0')
    $clean = $body.IndexOf("Get-UninstallCleanup")
    $uninstall = $body.IndexOf("Adb uninstall app.toque")
    $flash = $body.IndexOf("Invoke-FlashTool")
    $run -gt 0 -and $check -gt $run -and $clean -gt $check -and $uninstall -gt $clean -and $flash -gt $uninstall -and
        ($body -match 'if \(\$LASTEXITCODE -ne 0\) \{ Fail \("cannot copy restore\.sh')
}
Check "restore-robot.ps1 always targets one device, from its own folder, and checks push, script, cleanup and uninstall" {
    $ps = Get-Content (Join-Path (Split-Path (Split-Path $PSScriptRoot)) "tools\restore-robot.ps1") -Raw
    $push = $ps.IndexOf('Invoke-Adb push (Join-Path $PSScriptRoot "robot\restore.sh")')
    $run = $ps.IndexOf("echo exit=")
    $clean = $ps.IndexOf("Get-UninstallCleanup")
    $uninstall = $ps.IndexOf("Invoke-Adb uninstall app.toque")
    # no adb call without the target, except devices/connect before the target is chosen
    $bare = [regex]::Matches($ps, '& \$adb (?!@target|connect|devices)')
    $push -gt 0 -and $run -gt $push -and $clean -gt $run -and $uninstall -gt $clean -and $bare.Count -eq 0 -and
        ($ps -match '\$target = @\("-s", \$Serial\)') -and ($ps -notmatch "tools\\robot\\restore\.sh")
}

# ------------------------------------- the installer zip published by release.yml (TOOL-N2)
# The zip is rebuilt here from the list in release.yml, then every script in it must find what it loads.
$RepoRoot = Split-Path (Split-Path $PSScriptRoot)
Check "a download that fails leaves no file behind" {
    $dest = Join-Path $W0 "dl\file.bin"; New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    try { Fetch "http://127.0.0.1:9/nothing" $dest } catch {}
    -not (Test-Path $dest) -and -not (Test-Path "$dest.part")
}

# prepare's APK: Fetch replaced by a copy of local files ($script:FakeNet: url -> file, or "fail").
$script:FakeNet = @{}
function Fetch([string]$url, [string]$dest, [string]$referer = "") {
    $src = $script:FakeNet[$url]
    if (-not $src -or $src -eq "fail") { throw "network down ($url)" }
    Copy-Item -Force $src $dest
}
function New-FakeRelease([string]$tag, [string]$apkBody, [string]$sumsLine) {
    $dir = Join-Path $W0 ("net-" + $tag); New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $apk = Join-Path $dir "BaeCuisine-$tag.apk"; Set-Content -Path $apk -Value $apkBody -NoNewline
    $assets = @(@{ name = "BaeCuisine-$tag.apk"; browser_download_url = "net://$tag/apk" })
    $script:FakeNet["net://$tag/apk"] = $apk
    if ($sumsLine -ne "") {   # "" (or $null, which [string] turns into ""): the release publishes no SHA256SUMS
        $sf = Join-Path $dir "SHA256SUMS"; Set-Content -Path $sf -Value $sumsLine.Replace("{sha}", (Sha $apk)) -NoNewline
        $assets += @{ name = "SHA256SUMS"; browser_download_url = "net://$tag/sums" }
        $script:FakeNet["net://$tag/sums"] = $sf
    }
    return @{ tag_name = $tag; assets = $assets }
}
$Downloads = Join-Path $W0 "downloads"; New-Item -ItemType Directory -Force -Path $Downloads | Out-Null
function Get-InstallableApk { @($ApkPatterns | ForEach-Object { Get-ChildItem $Downloads -Filter $_ -ErrorAction SilentlyContinue }) }

Check "prepare: an APK whose SHA256SUMS cannot be fetched is left unverified, and install refuses it" {
    $rel = New-FakeRelease "9.0.1" "apk bytes" "{sha}  BaeCuisine-9.0.1.apk"
    $script:FakeNet["net://9.0.1/sums"] = "fail"
    $threw = $false
    try { [void](Save-ReleaseApk $rel $rel.assets[0]) } catch { $threw = $true }
    $left = Join-Path $Downloads "BaeCuisine-9.0.1.apk.unverified"
    $installable = @(Get-InstallableApk | Where-Object { $_.Name -like "*9.0.1*" })
    # the old wizard's way: a file under its final name with no verdict is refused too
    Copy-Item $left (Join-Path $Downloads "BaeCuisine-9.0.1.apk")
    $p = Get-DownloadedApkProblem (Join-Path $Downloads "BaeCuisine-9.0.1.apk")
    Remove-Item (Join-Path $Downloads "BaeCuisine-9.0.1.apk")
    $threw -and (Test-Path $left) -and $installable.Count -eq 0 -and $p -match "SHA256SUMS"
}
Check "prepare: once SHA256SUMS is reachable, the provisional APK is verified and becomes installable" {
    $rel = New-FakeRelease "9.0.1" "apk bytes" "{sha}  BaeCuisine-9.0.1.apk"
    $r = Save-ReleaseApk $rel $rel.assets[0]
    $dest = Join-Path $Downloads "BaeCuisine-9.0.1.apk"
    $r -eq "verified" -and (Test-Path $dest) -and -not (Test-Path "$dest.unverified") -and $null -eq (Get-DownloadedApkProblem $dest) -and
        (Save-ReleaseApk $rel $rel.assets[0]) -eq "kept"
}
Check "prepare: an APK that does not match SHA256SUMS is deleted; install refuses one changed after prepare" {
    $rel = New-FakeRelease "9.0.2" "apk bytes 2" ("0" * 64 + "  BaeCuisine-9.0.2.apk")
    $r = Save-ReleaseApk $rel $rel.assets[0]
    $gone = -not (Test-Path (Join-Path $Downloads "BaeCuisine-9.0.2.apk")) -and -not (Test-Path (Join-Path $Downloads "BaeCuisine-9.0.2.apk.unverified"))
    $dest = Join-Path $Downloads "BaeCuisine-9.0.1.apk"
    Add-Content -Path $dest -Value "tampered"
    $r -eq "mismatch" -and $gone -and (Get-DownloadedApkProblem $dest) -match "changed"
}
Check "prepare: a release without SHA256SUMS is recorded as such, and verified once it publishes them" {
    $rel = New-FakeRelease "9.0.3" "apk bytes 3" $null
    $r1 = Save-ReleaseApk $rel $rel.assets[0]
    $again = Save-ReleaseApk $rel $rel.assets[0]   # kept, but still said unchecked
    $dest = Join-Path $Downloads "BaeCuisine-9.0.3.apk"
    $rec1 = (Get-State)["apk-sha256-BaeCuisine-9.0.3.apk"]
    $rel2 = New-FakeRelease "9.0.3" "apk bytes 3" "{sha}  BaeCuisine-9.0.3.apk"
    $r2 = Save-ReleaseApk $rel2 $rel2.assets[0]
    $r1 -eq "nosums" -and $again -eq "nosums" -and $rec1 -eq ("nosums:" + (Sha $dest)) -and $null -eq (Get-DownloadedApkProblem $dest) -and
        $r2 -eq "verified" -and (Get-State)["apk-sha256-BaeCuisine-9.0.3.apk"] -eq (Sha $dest)
}
Check "install checks a downloaded APK (Get-DownloadedApkProblem) before reaching the robot" {
    $body = Get-FunctionText $SetupScript "Step-Install"
    $check = $body.IndexOf("Get-DownloadedApkProblem `$apkPath")
    $check -gt 0 -and $check -lt $body.IndexOf("Get-Adb") -and $check -lt $body.IndexOf("install-robot.ps1")
}

# ----------------------------------------------------------------- whole steps (separate process)
Check "an unexpected error ends with STOP and exit code 2" {
    $w = New-Work "broken-state"; Set-Content (Join-Path $w "state.json") "{broken"
    $r = Invoke-Step "status" $w
    $r.Code -eq 2 -and $r.Out -match "STOP:"
}
Check "status on a fresh PC (no adb anywhere) says 'Next step: prepare' instead of a STOP" {
    $w = New-Work "fresh-pc"
    $saved = $env:LOCALAPPDATA, $env:Path
    try {
        # adb neither in the work folder, nor in the SDK, nor in PATH: and so no adb server is ever started here
        $env:LOCALAPPDATA = Join-Path $Root "no-localappdata"
        $env:Path = "$env:SystemRoot\System32;$PSHOME"
        $r = Invoke-Step "status" $w
    } finally { $env:LOCALAPPDATA, $env:Path = $saved }
    $r.Code -eq 0 -and $r.Out -match "Next step: prepare" -and $r.Out -notmatch "STOP:"
}
Check "a second step in the same work folder is refused while one is running (lock)" {
    $w = New-Work "locked"
    $held = [IO.File]::Open((Join-Path $w "setup.lock"), "OpenOrCreate", "ReadWrite", "None")
    try { $r = Invoke-Step "backup" $w } finally { $held.Dispose() }
    $after = Invoke-Step "restore" $w   # lock released: the step runs (and stops on its own check)
    $r.Code -eq 2 -and $r.Out -match "already running" -and $after.Out -notmatch "already running"
}
Check "an incomplete readback is set aside, so the next run reads again" {
    $w = New-Work "incomplete"
    New-FakeBoot (Join-Path $w "backup\boot-original.img") -size 1000000
    New-FakeBoot (Join-Path $w "backup\recovery-original.img") -fill 2
    $r = Invoke-Step "backup" $w
    $r.Code -eq 2 -and -not (Test-Path (Join-Path $w "backup\boot-original.img")) -and
        @(Get-ChildItem (Join-Path $w "backup") -Filter "*.bad-*").Count -eq 2
}
Check "backup refuses a robot that is not a Connect" {
    $w = New-Work "smart"
    New-FakeBoot (Join-Path $w "backup\boot-original.img") -kernelAddr 0x40080000
    New-FakeBoot (Join-Path $w "backup\recovery-original.img") -kernelAddr 0x40080000 -fill 2
    $r = Invoke-Step "backup" $w
    $r.Code -eq 2 -and $r.Out -match "Connect" -and -not ((Get-Content (Join-Path $w "state.json") -Raw -ErrorAction SilentlyContinue) -match "done-backup")
}
Check "backup is refused when another work folder already holds one" {
    $other = New-Work "other"
    Set-Content (Join-Path $other "state.json") '{"done-backup": "2026-12-01T10:00:00"}'
    $w = New-Work "second"
    $out = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $SetupScript -Step backup -Work $w -OtherWorks $other 2>&1 | Out-String
    $LASTEXITCODE -eq 2 -and $out -match [regex]::Escape($other)
}
Check "flash-twrp refuses backups changed since they were verified" {
    $w = New-Work "changed"
    New-FakeBoot (Join-Path $w "backup\boot-original.img")
    New-FakeBoot (Join-Path $w "backup\recovery-original.img") -fill 2
    Set-Content (Join-Path $w "state.json") ('{"done-backup": "x", "boot-original-sha256": "' + ("0" * 64) + '", "recovery-original-sha256": "' + (Sha (Join-Path $w "backup\recovery-original.img")) + '"}')
    $r = Invoke-Step "flash-twrp" $w
    $r.Code -eq 2 -and $r.Out -match "changed"
}
Check "flash-root refuses a boot-magisk.img other than the one prepared" {
    $w = New-Work "magisk-changed"
    New-FakeBoot (Join-Path $w "backup\boot-original.img")
    New-FakeBoot (Join-Path $w "backup\recovery-original.img") -fill 2
    New-FakeBoot (Join-Path $w "boot-magisk.img") -fill 3
    $s = @{ "done-backup" = "x"; "done-root" = "x"; "boot-original-sha256" = (Sha (Join-Path $w "backup\boot-original.img"))
            "recovery-original-sha256" = (Sha (Join-Path $w "backup\recovery-original.img")); "boot-magisk-sha256" = ("0" * 64) }
    $s | ConvertTo-Json | Set-Content (Join-Path $w "state.json")
    $r = Invoke-Step "flash-root" $w
    $r.Code -eq 2 -and $r.Out -match "boot-magisk"
}
Check "install refuses an APK in downloads that prepare did not verify (whole step)" {
    $w = New-Work "unverified-apk"
    New-Item -ItemType Directory -Force -Path (Join-Path $w "downloads") | Out-Null
    Set-Content (Join-Path $w "downloads\BaeCuisine-9.9.9.apk") "not checked"
    $r = Invoke-Step "install" $w
    $r.Code -eq 2 -and $r.Out -match "SHA256SUMS" -and $r.Out -notmatch "adb does not see"
}
Check "restore refuses to run without verified backups" {
    $w = New-Work "restore"
    $r = Invoke-Step "restore" $w
    $r.Code -eq 2 -and $r.Out -match "backup"
}

Remove-Item -Recurse -Force $Root -ErrorAction SilentlyContinue
Write-Host ""
Write-Host ("{0} tests, {1} failed" -f $script:count, $script:failures)
if ($script:failures -gt 0) { exit 1 }
