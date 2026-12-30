# Toque setup for the Monsieur Cuisine Connect (SKMC 1200), step by step, from a Windows PC.
# Written to be driven by an AI agent (see AGENTS.md) or by hand. Every step is safe to re-run.
#
#   powershell -ExecutionPolicy Bypass -File tools\setup\toque-setup.ps1 -Step status
#
# Steps, in order: status, prepare, driver, backup, flash-twrp, root, flash-root, android,
# install, wifi, cleanup. "restore" writes the original boot and recovery back (undo). Lines starting with "HUMAN:" are actions only a person can do
# (unscrewing, cables, power switch, Windows security prompts, a tap on the robot's screen).
# A step that needs one stops and says so; run it again once the person is done.
param(
    [ValidateSet("status", "prepare", "driver", "backup", "flash-twrp", "root", "flash-root", "android", "install", "wifi", "cleanup", "restore")]
    [string]$Step = "status",
    [string]$Work = "C:\Toque",
    [string]$Apk = "",
    [string]$Ip = "",
    [int]$WaitSeconds = 180,
    # restore: do not remove Toque first (robot unreachable over adb). The stock motor service then stays disabled.
    [switch]$KeepApp,
    # Other work folders an installation may have been started in (the wizard used C:\BaeCuisine). Tests replace it.
    [string[]]$OtherWorks = @("C:\Toque", "C:\BaeCuisine")
)
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Repo = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
# Get-UninstallCleanup (and the model rules), shared with install-robot.ps1 and restore-robot.ps1: functions only.
. (Join-Path $Repo "tools\robot-model.ps1")
$Downloads = Join-Path $Work "downloads"
$Backup = Join-Path $Work "backup"
$StateFile = Join-Path $Work "state.json"
$Log = Join-Path $Work "setup-log.txt"

# Known-good files (SHA-256). The scatter and TWRP come from github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack.
$Known = @{
    Magisk     = @{ Url = "https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk"; Sha = "2c8a488b9a5293e578e95ae4f07e3c57aba4feec4a52ca4dd852a2692d6dd4e8" }
    HackZip    = @{ Url = "https://github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack/archive/refs/heads/master.zip" }
    Twrp       = @{ Sha = "fc9ac999fc3b0a6c0cb563f39359084a6fcc211aeb42e7b754990afa4b543d3e"; Size = 11452416 }
    Scatter    = @{ Sha = "13b8260dba9e4efba874c09e35803af43cc69556ba0f1937226240b0ab318364" }
    Tools      = @{ Url = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip" }
    DriverCab  = @{ Name = "20896845_fdc6bb5aa9a9bac99adf85d931d6c21d1130a96e.cab"; Sha = "ce72e97c07582ad41debfaeee6f6284ecd28285df5f9caa05193653fb236561f"
                    Url = "https://catalog.s.download.windowsupdate.com/d/msdownload/update/driver/drvs/2016/07/20896845_fdc6bb5aa9a9bac99adf85d931d6c21d1130a96e.cab" }
    FlashTool  = @{ Sha = "67e9eb48161087d43eca845b2dc0e9beacac3c0381bd1ce7989d48b17e2084a7" }
    FlashDA    = @{ Sha = "9cbf39f3925fe88d18bd4c4e45dd1c01741bf7a31a4f69252dfb318d229c0346" }
    # SP Flash Tool v5.1924 is only published as a RAR protected by the password shown on its download page.
    # Sha: the archive's SHA-256, checked BEFORE anything is extracted when it is set. Not pinned yet: no trusted
    # measurement of the official .rar exists in this repository, and a value is never guessed. Until then the
    # archive is opened in a quarantine folder and only moved into place once flash_tool.exe and the DA match.
    FlashRar   = @{ Url = "https://spflashtool.com/files/SP_Flash_Tool_v5.1924_Win.rar"; Referer = "https://spflashtool.com/download/"; Password = "spflashtool.com"; Sha = "" }
    # Official 7-Zip, used without installing it: 7zr.exe opens the 7-Zip 23.01 package, whose 7z.exe reads RAR.
    SevenZr    = @{ Url = "https://www.7-zip.org/a/7zr.exe"; Sha = "256feca8e274e5da655e2a284fabafd9f554365eb164862089dacd4e8276d282" }
    SevenZip   = @{ Url = "https://www.7-zip.org/a/7z2301-x64.exe"; Sha = "26cb6e9f56333682122fafe79dbcdfd51e9f47cc7217dccd29ac6fc33b5598cd" }
    Releases   = "https://api.github.com/repos/rhaiza93/bae-cuisine/releases/latest"
}
$ApkPatterns = "BaeCuisine-*.apk", "Toque-*.apk"
$PartitionSize = 16777216   # boot and recovery: 16 MiB each
# Kernel load address in the boot image header of the Connect (MT6580, 32-bit, RAM at 0x80000000): 0x80008000.
# A Monsieur Cuisine Smart (MT8167, 64-bit) loads its kernel around 0x40080000.
$ConnectKernelBase = 0x80000000L
# This wizard is for the Connect only. A Smart is not flashed here: its rooting is manual and
# written up on its own, and none of the Connect's addresses or checksums apply to it.
$SmartPointer = "This wizard writes to a Connect only, never to a Smart: the Smart's procedure is another one (OEM unlock from Android, Magisk applied on the robot itself) and is written in docs/INSTALLATION-SMART.fr.md, with its open points. Nothing was written."
$ByName = "/dev/block/platform/mtk-msdc.0/11120000.msdc0/by-name"

# ---------------------------------------------------------------- helpers

function Say([string]$text) {
    Write-Host $text
    try { Add-Content -Path $Log -Value ("{0:yyyy-MM-dd HH:mm:ss} {1}" -f (Get-Date), $text) -Encoding UTF8 } catch {}
}
function Human([string]$text) { Say ("HUMAN: " + $text) }
function Ok([string]$text) { Say ("OK: " + $text) }
function Fail([string]$text) { Say ("STOP: " + $text); exit 2 }
function NeedHuman([string]$text) { Human $text; Say "Run this step again when it is done."; exit 3 }

function Get-State {
    if (Test-Path $StateFile) {
        $o = Get-Content $StateFile -Raw | ConvertFrom-Json
        $h = @{}
        foreach ($p in $o.PSObject.Properties) { $h[$p.Name] = $p.Value }
        return $h
    }
    return @{}
}
function Set-State([string]$key, $value) {
    $s = Get-State
    $s[$key] = $value
    $tmp = "$StateFile.tmp"
    ($s | ConvertTo-Json -Depth 5) | Set-Content -Path $tmp -Encoding UTF8
    Move-Item -Force $tmp $StateFile
}
function Remove-State([string[]]$keys) {
    $s = Get-State
    foreach ($k in $keys) { [void]$s.Remove($k) }
    $tmp = "$StateFile.tmp"
    ($s | ConvertTo-Json -Depth 5) | Set-Content -Path $tmp -Encoding UTF8
    Move-Item -Force $tmp $StateFile
}
function Sha([string]$path) { (Get-FileHash -Algorithm SHA256 -Path $path).Hash.ToLowerInvariant() }

# SHA-256 given for $name in a sha256sum file ("<hash>  <name>" or "<hash> *<name>"), lower case, or $null.
function Get-ShaFromSums([string]$sums, [string]$name) {
    foreach ($l in ($sums -split "`r?`n")) {
        if ($l -match '^([0-9a-fA-F]{64}) [ *](.+?)\s*$' -and $Matches[2] -eq $name) { return $Matches[1].ToLowerInvariant() }
    }
    return $null
}

# Downloads into "<dest>.part", renamed only once complete: an interrupted download never stays in the cache.
function Fetch([string]$url, [string]$dest, [string]$referer = "") {
    Say ("Downloading " + $url)
    $h = @{ "User-Agent" = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) bae-setup" }
    if ($referer) { $h["Referer"] = $referer }
    $part = "$dest.part"
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $part -Headers $h
        Move-Item -Force $part $dest
    } finally {
        if (Test-Path $part) { Remove-Item -Force $part }
    }
}

# A file with a known SHA-256: downloaded again if missing or different (a truncated copy, for example).
function Get-Verified([string]$url, [string]$dest, [string]$sha, [string]$referer = "") {
    if ((Test-Path $dest) -and (Sha $dest) -eq $sha) { return $true }
    if (Test-Path $dest) { Remove-Item -Force $dest }
    Fetch $url $dest $referer
    if ((Sha $dest) -eq $sha) { return $true }
    Remove-Item -Force $dest
    return $false
}

# The latest release's APK, kept in $Downloads under its own name only once it matches the release's SHA256SUMS
# (release.yml). Until then it is "<name>.unverified", a name 'install' never takes: a failure between the download
# and the comparison (network, 404, API limit) leaves nothing installable behind. The verdict is recorded in
# state.json ("apk-sha256-<name>": its SHA-256, or "nosums:<SHA-256>" when the release publishes no SHA256SUMS),
# and 'install' compares the file to it again (Get-DownloadedApkProblem). SHA256SUMS comes from the same place as
# the APK: it rules out a truncated or swapped file, it is no substitute for the signature, which Android checks
# itself on every update. Returns "verified", "kept" (already verified), "nosums" (no SHA256SUMS to compare it to,
# now or when it was downloaded) or "mismatch" (file deleted);
# a download error is thrown, and the provisional file stays provisional.
function Save-ReleaseApk($rel, $asset) {
    $dest = Join-Path $Downloads $asset.name
    $wait = "$dest.unverified"
    $key = "apk-sha256-" + $asset.name
    $sums = $rel.assets | Where-Object { $_.name -eq "SHA256SUMS" } | Select-Object -First 1
    $unchecked = "$((Get-State)[$key])".StartsWith("nosums:")
    if ((Test-Path $dest) -and -not (Get-DownloadedApkProblem $dest) -and -not ($sums -and $unchecked)) { if ($unchecked) { return "nosums" } else { return "kept" } }
    # Anything not verified (a file left by an older wizard, a release that has since published its sums) is provisional again.
    Remove-State @($key)
    if (Test-Path $dest) { Move-Item -Force $dest $wait }
    if (-not (Test-Path $wait)) { Fetch $asset.browser_download_url $wait }
    if ($sums) {
        $sumsFile = Join-Path $Downloads ("SHA256SUMS-" + $rel.tag_name)
        Fetch $sums.browser_download_url $sumsFile
        $want = Get-ShaFromSums (Get-Content $sumsFile -Raw) $asset.name
        if (-not $want -or (Sha $wait) -ne $want) { Remove-Item -Force $wait; return "mismatch" }
        Move-Item -Force $wait $dest
        Set-State $key $want
        return "verified"
    }
    $sha = Sha $wait
    Move-Item -Force $wait $dest
    Set-State $key ("nosums:" + $sha)
    return "nosums"
}

# What forbids installing an APK that 'prepare' downloaded, or $null: it must be the very file 'prepare' compared to
# its release's SHA256SUMS (or recorded as published without one). An APK passed with -Apk is the person's choice.
function Get-DownloadedApkProblem([string]$path) {
    $name = Split-Path -Leaf $path
    $record = "$((Get-State)["apk-sha256-" + $name])"
    if ($record -eq "") { return "$name was not checked against the SHA256SUMS of its release ('prepare' could not get it, or an older wizard downloaded it). Run 'prepare' again, which checks it, or pass -Apk <file> if you trust that file." }
    $want = $record -replace "^nosums:", ""
    if ((Sha $path) -ne $want) { return "$name has changed since 'prepare' checked it: delete it and run 'prepare' again." }
    return $null
}

# Downloads SP Flash Tool v5.1924 and extracts it into $Work\SP_Flash_Tool. Returns $true when done.
# The archive is extracted into a quarantine folder first; only a copy whose flash_tool.exe and
# MTK_AllInOne_DA.bin match v5.1924 is moved to $Work\SP_Flash_Tool, the only place flash_tool is run from.
function Get-SpFlashTool {
    try {
        $rar = Join-Path $Downloads "SP_Flash_Tool_v5.1924_Win.rar"
        if (-not (Test-Path $rar) -or (Get-Item $rar).Length -lt 10MB) { Fetch $Known.FlashRar.Url $rar $Known.FlashRar.Referer }
        if ($Known.FlashRar.Sha -and (Sha $rar) -ne $Known.FlashRar.Sha) {
            Remove-Item -Force $rar
            Say "SP Flash Tool archive checksum differs from the known one: deleted, not extracted."
            return $false
        }
        $zr = Join-Path $Downloads "7zr.exe"
        if (-not (Get-Verified $Known.SevenZr.Url $zr $Known.SevenZr.Sha)) { Say "7zr.exe checksum differs from the known one: not used."; return $false }
        $pkg = Join-Path $Downloads "7z2301-x64.exe"
        if (-not (Get-Verified $Known.SevenZip.Url $pkg $Known.SevenZip.Sha)) { Say "7-Zip package checksum differs from the known one: not used."; return $false }
        $seven = Join-Path $Downloads "7zip"
        & $zr x -y "-o$seven" $pkg 7z.exe 7z.dll | Out-Null
        $stage = Join-Path $Downloads "SP_Flash_Tool-quarantine"
        if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
        & (Join-Path $seven "7z.exe") x -y ("-p" + $Known.FlashRar.Password) "-o$stage" $rar | Out-Null
        $p = Get-FlashToolProblem $stage
        if ($p) {
            Remove-Item -Recurse -Force $stage
            Remove-Item -Force $rar
            Say ("SP Flash Tool archive rejected, nothing kept: " + $p)
            return $false
        }
        $dest = Join-Path $Work "SP_Flash_Tool"
        if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
        Move-Item (Split-Path (Find-FlashToolExe $stage)) $dest
        if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
        return [bool](Get-FlashTool)
    } catch { Say ("SP Flash Tool download failed: " + $_.Exception.Message); return $false }
}

# flash_tool.exe somewhere under $dir (the archive may hold a sub-folder), or $null.
function Find-FlashToolExe([string]$dir) {
    if (-not (Test-Path $dir)) { return $null }
    $exe = Get-ChildItem -Path $dir -Filter flash_tool.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($exe) { return $exe.FullName }
    return $null
}

# What is wrong with the SP Flash Tool found under $dir (v5.1924: flash_tool.exe and its DA), or $null.
function Get-FlashToolProblem([string]$dir) {
    $tool = Find-FlashToolExe $dir
    if (-not $tool) { return "no flash_tool.exe in it." }
    $da = Join-Path (Split-Path $tool) "MTK_AllInOne_DA.bin"
    if ((Sha $tool) -ne $Known.FlashTool.Sha) { return "flash_tool.exe differs from v5.1924 (SHA-256)." }
    if (-not (Test-Path $da) -or (Sha $da) -ne $Known.FlashDA.Sha) { return "MTK_AllInOne_DA.bin missing or different from v5.1924 (SHA-256)." }
    return $null
}

# -Quiet: $null when adb is missing (status on a fresh PC), instead of a STOP.
function Get-Adb([switch]$Quiet) {
    $candidates = @(
        (Join-Path $Work "platform-tools\adb.exe"),
        (Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe")
    )
    foreach ($c in $candidates) { if (Test-Path $c) { return $c } }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($Quiet) { return $null }
    Fail "adb not found: run the 'prepare' step first."
}

# Serial of the robot chosen by Get-AdbState: every adb command targets it (-s), so a robot seen
# twice (USB and Wi-Fi) or another phone never gives "more than one device".
$script:AdbSerial = ""

function Adb {
    $adb = Get-Adb
    $a = @($args)
    if ($script:AdbSerial -and $a.Count -gt 0 -and @("devices", "connect", "disconnect", "-s") -notcontains $a[0]) { $a = @("-s", $script:AdbSerial) + $a }
    # adb reports progress on stderr: PowerShell 5.1 would turn it into a fatal error.
    $ErrorActionPreference = "Continue"
    $out = & $adb @a 2>&1 | ForEach-Object { "$_" } | Out-String
    return $out.Trim()
}

# Picks the robot in "adb devices" output. With -Ip: that exact address. Otherwise the USB device
# (Wi-Fi entries contain ":port"), or the only Wi-Fi one. @{ Serial; State }, @{ Ambiguous } or $null.
function Select-AdbDevice([string]$devices, [string]$ip) {
    $rows = @()
    foreach ($l in ($devices -split "`r?`n")) {
        if ($l -notmatch "^(\S+)\t(\S+)") { continue }
        $rows += @{ Serial = $Matches[1]; State = $Matches[2] }
    }
    if ($ip -ne "") { $rows = @($rows | Where-Object { $_.Serial -eq $ip -or $_.Serial -like "${ip}:*" }) }
    else {
        $usb = @($rows | Where-Object { $_.Serial -notmatch ":" })
        if ($usb.Count -gt 0) { $rows = $usb }
    }
    if ($rows.Count -eq 0) { return $null }
    if ($rows.Count -gt 1) { return @{ Ambiguous = $true } }
    return $rows[0]
}

# State of the robot as adb sees it: "recovery" (TWRP), "device" (Android), "unauthorized", or "".
function Get-AdbState {
    $d = Select-AdbDevice (Adb devices) $Ip
    if (-not $d) { return "" }
    if ($d.Ambiguous) { Fail "Several Android devices are connected to the PC: unplug the others (phones, tablets) and keep only the robot." }
    $script:AdbSerial = $d.Serial
    return $d.State
}

function Wait-AdbState([string[]]$wanted, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        $st = Get-AdbState
        if ($wanted -contains $st) { return $st }
        Start-Sleep -Seconds 3
    }
    return Get-AdbState
}

# What is wrong with a 16 MiB boot/recovery image, or $null. Also refuses a robot other than the
# Connect (kernel load address of another chip, see $ConnectKernelBase).
function Get-BootImageProblem([string]$path, [string]$what) {
    if (-not (Test-Path $path)) { return "$what missing: $path" }
    $len = (Get-Item $path).Length
    if ($len -ne $PartitionSize) { return ("$what has the wrong size ({0} bytes, expected {1}): incomplete readback." -f $len, $PartitionSize) }
    $fs = [IO.File]::OpenRead($path)
    try {
        $head = New-Object byte[] 16
        [void]$fs.Read($head, 0, 16)
    } finally { $fs.Close() }
    if ([Text.Encoding]::ASCII.GetString($head, 0, 8) -ne "ANDROID!") { return "$what is not an Android boot image (no ANDROID! header): do not continue." }
    $kernel = [long][BitConverter]::ToUInt32($head, 12)
    if (($kernel -band 0xF0000000L) -ne $ConnectKernelBase) {
        return ("$what loads its kernel at 0x{0:x8}, not at 0x8000xxxx like the Monsieur Cuisine Connect (MT6580): this robot is not a Connect SKMC 1200 (a Smart SKMS 1200, loading around 0x4008xxxx, for example). " -f $kernel) + $SmartPointer
    }
    return $null
}

function Test-BootImage([string]$path, [string]$what) {
    $p = Get-BootImageProblem $path $what
    if ($p) { Fail $p }
}

# SHA-256 of the first $length bytes of a file.
function Get-PrefixSha([string]$path, [long]$length) {
    $fs = [IO.File]::OpenRead($path)
    try {
        $buf = New-Object byte[] $length
        $n = 0
        while ($n -lt $length) { $r = $fs.Read($buf, $n, $length - $n); if ($r -le 0) { break }; $n += $r }
        if ($n -lt $length) { return "" }
        $sha = [Security.Cryptography.SHA256]::Create()
        try { return (($sha.ComputeHash($buf) | ForEach-Object { $_.ToString("x2") }) -join "") } finally { $sha.Dispose() }
    } finally { $fs.Close() }
}

# SHA-256 of every boot-magisk.img prepared in a known work folder (this one and the others).
function Get-MagiskShas {
    $out = @()
    foreach ($w in @($Work) + @($OtherWorks)) {
        $f = Join-Path $w "state.json"
        if (-not (Test-Path $f)) { continue }
        try { $v = (Get-Content $f -Raw | ConvertFrom-Json)."boot-magisk-sha256"; if ($v) { $out += [string]$v } } catch {}
        $img = Join-Path $w "boot-magisk.img"
        if (Test-Path $img) { $out += (Sha $img) }
    }
    return $out
}

# A boot backup that is not the original firmware: TWRP or the Magisk boot already in the partition.
# Such a "backup" would make Magisk patch TWRP and lose the only way back. A recovery that already
# holds TWRP (earlier hack) is fine: only the boot is patched, and TWRP goes into recovery anyway.
function Get-OriginalProblem([string]$path, [string]$what, [switch]$Recovery) {
    $p = Get-BootImageProblem $path $what
    if ($p) { return $p }
    if ($Recovery) { return $null }
    if ((Get-PrefixSha $path $Known.Twrp.Size) -eq $Known.Twrp.Sha) {
        return "$what contains TWRP, not the original firmware: TWRP was already flashed. Find the original backup (another work folder, a USB stick) and put it in $Backup."
    }
    if ((Get-MagiskShas) -contains (Sha $path)) {
        return "$what is the Magisk boot, not the original firmware. Find the original backup (another work folder, a USB stick) and put it in $Backup."
    }
    return $null
}

# One installation, one work folder: a backup made in another folder (the wizard used C:\BaeCuisine)
# means the robot may already be modified, and a new readback would not be the original.
function Get-OtherWorkProblem {
    if ((Get-State).ContainsKey("done-backup")) { return $null }
    $here = [IO.Path]::GetFullPath($Work).TrimEnd("\")
    foreach ($w in $OtherWorks) {
        if (-not $w -or [IO.Path]::GetFullPath($w).TrimEnd("\") -eq $here) { continue }
        $f = Join-Path $w "state.json"
        if (-not (Test-Path $f)) { continue }
        $done = $false
        try { $done = [bool]((Get-Content $f -Raw | ConvertFrom-Json)."done-backup") } catch {}
        if ($done) { return "An installation was already started in $w (its backup is there, and the robot may already be modified). Continue it there: add -Work `"$w`" to every step." }
    }
    return $null
}

function Assert-SingleWork {
    $p = Get-OtherWorkProblem
    if ($p) { Fail $p }
}

# Before anything is written to the robot: the backups are still the ones verified by 'backup'.
function Assert-Backups {
    $s = Get-State
    if (-not $s.ContainsKey("done-backup")) { Fail "Run 'backup' first: never flash without the backups." }
    foreach ($n in "boot", "recovery") {
        $f = Join-Path $Backup "$n-original.img"
        $p = Get-OriginalProblem $f "$n-original.img" -Recovery:($n -eq "recovery")
        if ($p) { Fail $p }
        $want = $s["$n-original-sha256"]
        if (-not $want -or (Sha $f) -ne $want) { Fail "$n-original.img changed since 'backup' verified it (SHA-256 differs): nothing was written. Put the original backup back in $Backup." }
    }
}

function Assert-Twrp {
    $twrp = Join-Path $Work "hack\recovery.img"
    if (-not (Test-Path $twrp) -or (Sha $twrp) -ne $Known.Twrp.Sha) { Fail "TWRP (hack\recovery.img) missing or its checksum differs: run 'prepare' again. Nothing was written." }
    return $twrp
}

# TWRP 3.0.2's unzip cannot read the Magisk APK (zip-aligned: "invalid zip magic"). twrp-root.sh only needs
# these files: copy them, unchanged, into a plain zip that old unzip reads.
function New-MagiskFlat([string]$apk, [string]$dest) {
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $names = "assets/boot_patch.sh", "assets/util_functions.sh", "assets/stub.apk",
        "lib/armeabi-v7a/libmagiskboot.so", "lib/armeabi-v7a/libmagiskinit.so", "lib/armeabi-v7a/libmagisk.so",
        "lib/armeabi-v7a/libinit-ld.so", "lib/armeabi-v7a/libbusybox.so"
    $tmp = "$dest.tmp"
    if (Test-Path $tmp) { Remove-Item -Force $tmp }
    $src = [IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $out = [IO.Compression.ZipFile]::Open($tmp, "Create")
        try {
            foreach ($n in $names) {
                $e = $src.GetEntry($n)
                if (-not $e) { throw "$n missing from the Magisk APK" }
                $ne = $out.CreateEntry($n, [IO.Compression.CompressionLevel]::Optimal)
                $r = $e.Open(); $w = $ne.Open()
                try { $r.CopyTo($w) } finally { $w.Dispose(); $r.Dispose() }
            }
        } finally { $out.Dispose() }
    } finally { $src.Dispose() }
    Move-Item -Force $tmp $dest
    Ok "Magisk repacked for TWRP: $dest"
}

# Only $Work\SP_Flash_Tool, never another copy found elsewhere in the work folder (a quarantine, an old one).
function Get-FlashTool { return (Find-FlashToolExe (Join-Path $Work "SP_Flash_Tool")) }

function Get-MemoryIntegrity {
    try {
        $v = Get-ItemPropertyValue -Path "HKLM:\SYSTEM\CurrentControlSet\Control\DeviceGuard\Scenarios\HypervisorEnforcedCodeIntegrity" -Name Enabled -ErrorAction Stop
        return [int]$v -eq 1
    } catch { return $false }
}

function Get-MtkPort {
    try {
        return Get-PnpDevice -PresentOnly -ErrorAction Stop | Where-Object { $_.InstanceId -match "VID_0E8D" }
    } catch { return $null }
}

function Test-MtkDriver {
    $out = pnputil /enum-drivers | Out-String
    return $out -match "cdc-acm\.inf"
}

# A path as XML text: a work folder named with & or < must not break (or rewrite) the configuration.
function ConvertTo-XmlText([string]$text) { return [Security.SecurityElement]::Escape($text) }

# SP Flash Tool console configuration (flash_tool.exe -i file.xml).
function Write-FlashConfig([string]$name, [string]$commands, [string]$romList) {
    $tool = Get-FlashTool
    $da = ConvertTo-XmlText (Join-Path (Split-Path $tool) "MTK_AllInOne_DA.bin")
    $scatter = ConvertTo-XmlText (Join-Path $Work "hack\l706_dfbh_v_695scatter.txt")
    $xml = @"
<?xml version="1.0" encoding="UTF-8" ?>
<flashtool-config version="2.0">
    <general>
        <chip-name>MT6580</chip-name>
        <storage-type>EMMC</storage-type>
        <download-agent>$da</download-agent>
        <scatter>$scatter</scatter>
$romList
        <connection type="BromUSB" high-speed="true" power="AutoDetect" timeout-count="3600000" com-port="" />
    </general>
    <commands>
$commands
    </commands>
</flashtool-config>
"@
    $path = Join-Path $Work "spft-$name.xml"
    Set-Content -Path $path -Value $xml -Encoding UTF8
    return $path
}

# Download Only of boot (and optionally recovery); every other downloadable partition explicitly off.
function Write-DownloadConfig([string]$name, [string]$bootImage, [string]$recoveryImage) {
    $roms = @("            <rom index=""0"" enable=""false""></rom>", "            <rom index=""7"" enable=""false""></rom>")
    $roms += "            <rom index=""8"" enable=""true"">$(ConvertTo-XmlText $bootImage)</rom>"
    if ($recoveryImage) { $roms += "            <rom index=""9"" enable=""true"">$(ConvertTo-XmlText $recoveryImage)</rom>" }
    else { $roms += "            <rom index=""9"" enable=""false""></rom>" }
    foreach ($i in 11, 17, 19, 20, 21) { $roms += "            <rom index=""$i"" enable=""false""></rom>" }
    $romList = "        <rom-list>`r`n" + ($roms -join "`r`n") + "`r`n        </rom-list>"
    return Write-FlashConfig $name "        <download-only />" $romList
}

function Invoke-FlashTool([string]$config, [string]$what) {
    $tool = Get-FlashTool
    if (-not $tool) { Fail "SP Flash Tool missing: run 'prepare'." }
    Human "Robot switched OFF with its rear switch, USB A-A cable in the right-hand port marked 'Android USB'. Switch the robot ON as soon as the next line appears (the tool waits up to 1 hour)."
    Say ("Running SP Flash Tool (console mode): " + $what)
    $out = Join-Path $Work ("spft-" + [IO.Path]::GetFileNameWithoutExtension($config) + "-out.txt")
    $p = Start-Process -FilePath $tool -ArgumentList @("-i", "`"$config`"") -WorkingDirectory (Split-Path $tool) -Wait -PassThru -NoNewWindow -RedirectStandardOutput $out
    Say ("flash_tool exit code: " + $p.ExitCode + " (output: " + $out + ")")
    return $p.ExitCode
}

# ---------------------------------------------------------------- steps

function Step-Status {
    $s = Get-State
    Say ("Work folder: " + $Work)
    Say ("Done steps: " + (($s.Keys | Where-Object { $_ -like "done-*" } | ForEach-Object { $_.Substring(5) }) -join ", "))
    Say ("Memory integrity (blocks the MediaTek driver): " + $(if (Get-MemoryIntegrity) { "ON" } else { "off" }))
    Say ("MediaTek driver installed: " + $(if (Test-MtkDriver) { "yes" } else { "no" }))
    $tool = Get-FlashTool
    Say ("SP Flash Tool: " + $(if ($tool) { $tool } else { "missing" }))
    # Get-Adb would end with a STOP (exit, which no catch sees): on a fresh PC, status must still say "prepare".
    $adb = Get-Adb -Quiet
    if ($adb) { Say ("adb state: " + $(Get-AdbState)) }
    $order = "prepare", "driver", "backup", "flash-twrp", "root", "flash-root", "android", "install", "wifi"
    $other = Get-OtherWorkProblem
    if ($other) { Say ("WARNING: " + $other) }
    foreach ($o in $order) { if (-not $s.ContainsKey("done-$o")) { Say ("Next step: " + $o); return } }
    Say "Everything is done. Optional: 'cleanup' (removes the MediaTek driver so memory integrity can be turned back on)."
}

function Step-Prepare {
    New-Item -ItemType Directory -Force -Path $Work, $Downloads, $Backup | Out-Null

    # Android platform tools (adb)
    if (-not (Test-Path (Join-Path $Work "platform-tools\adb.exe"))) {
        $zip = Join-Path $Downloads "platform-tools.zip"
        Fetch $Known.Tools.Url $zip
        Expand-Archive -Path $zip -DestinationPath $Work -Force
    }
    Ok ("adb: " + (Get-Adb))

    # Magisk
    $magisk = Join-Path $Downloads "Magisk-v31.0.apk"
    if (-not (Get-Verified $Known.Magisk.Url $magisk $Known.Magisk.Sha)) { Fail "Magisk-v31.0.apk checksum mismatch (the download was deleted: run 'prepare' again)." }
    Ok "Magisk v31.0"

    # Scatter file and TWRP
    $hack = Join-Path $Work "hack"
    $twrp = Join-Path $hack "recovery.img"
    $scatter = Join-Path $hack "l706_dfbh_v_695scatter.txt"
    if (-not (Test-Path $twrp) -or -not (Test-Path $scatter)) {
        $zip = Join-Path $Downloads "Monsieur-Cuisine-Connect-Hack.zip"
        Fetch $Known.HackZip.Url $zip
        $tmp = Join-Path $Downloads "hack-tmp"
        if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
        Expand-Archive -Path $zip -DestinationPath $tmp -Force
        New-Item -ItemType Directory -Force -Path $hack | Out-Null
        Copy-Item (Get-ChildItem $tmp -Recurse -Filter recovery.img | Select-Object -First 1).FullName $twrp -Force
        Copy-Item (Get-ChildItem $tmp -Recurse -Filter l706_dfbh_v_695scatter.txt | Select-Object -First 1).FullName $scatter -Force
        Remove-Item -Recurse -Force $tmp
    }
    if ((Sha $twrp) -ne $Known.Twrp.Sha) { Fail "TWRP (recovery.img) checksum mismatch: do not flash it." }
    if ((Sha $scatter) -ne $Known.Scatter.Sha) { Fail "Scatter file checksum mismatch: this guide is only for the SKMC 1200." }
    Ok "TWRP and scatter file"

    # Toque APK (latest release)
    if ($Apk -eq "") {
        try {
            $rel = Invoke-RestMethod -Uri $Known.Releases -Headers @{ "User-Agent" = "toque-setup" }
            $asset = $rel.assets | Where-Object { $n = $_.name; $ApkPatterns | Where-Object { $n -like $_ } } | Select-Object -First 1
            if ($asset) {
                $dest = Join-Path $Downloads $asset.name
                switch (Save-ReleaseApk $rel $asset) {
                    "mismatch" { Fail ("The downloaded " + $asset.name + " does not match the SHA256SUMS of release " + $rel.tag_name + ": it was deleted. Run 'prepare' again; if it happens again, do not install it.") }
                    "nosums" { Say ("WARNING: release " + $rel.tag_name + " publishes no SHA256SUMS: the APK could not be checked before installing (Android still checks its signature).") }
                    default { Ok ("Bae " + $rel.tag_name + " matches its SHA256SUMS.") }
                }
                Ok ("Bae " + $rel.tag_name + ": " + $dest)
            } else { Say "No APK in the latest release: build it (see README) or pass -Apk later." }
        } catch { Say ("GitHub releases unreachable: " + $_.Exception.Message) }
    }

    # The MediaTek driver (Microsoft Update Catalog) and SP Flash Tool, checked by their SHA-256.
    $cab = Join-Path $Downloads $Known.DriverCab.Name
    if (-not (Test-Path $cab)) {
        try { [void](Get-Verified $Known.DriverCab.Url $cab $Known.DriverCab.Sha) } catch { Say ("Driver download failed: " + $_.Exception.Message) }
    }
    if (-not (Get-FlashTool)) { [void](Get-SpFlashTool) }
    $missing = $false
    if (-not (Test-Path $cab)) {
        $missing = $true
        Human ("MISSING: MediaTek PreLoader USB VCOM driver. In a browser, open https://www.catalog.update.microsoft.com/Search.aspx?q=MediaTek%20PreLoader%20USB%20VCOM , download the update whose file is named " + $Known.DriverCab.Name + " and save it as " + $cab)
    } elseif ((Sha $cab) -ne $Known.DriverCab.Sha) { Remove-Item -Force $cab; Fail "Driver .cab checksum mismatch: the file was deleted, run 'prepare' again." }
    else { Ok "MediaTek driver package" }
    $tool = Get-FlashTool
    if (-not $tool) {
        $missing = $true
        Human ("MISSING: SP Flash Tool v5.1924 for Windows. Download it from https://spflashtool.com/download (file SP_Flash_Tool_v5.1924_Win.rar, a RAR archive protected by the password shown on that page) and extract it into " + (Join-Path $Work "SP_Flash_Tool") + " so that flash_tool.exe is directly in that folder. The next 'prepare' checks flash_tool.exe and MTK_AllInOne_DA.bin.")
    } else {
        if (Get-FlashToolProblem (Join-Path $Work "SP_Flash_Tool")) {
            Fail "SP Flash Tool files differ from v5.1924 (flash_tool.exe or MTK_AllInOne_DA.bin checksum): download the official v5.1924 again."
        }
        Ok ("SP Flash Tool v5.1924: " + $tool)
    }
    if ($missing) { Say "Run this step again when it is done."; exit 3 }
    Set-State "done-prepare" (Get-Date).ToString("s")
    Ok "prepare done. Next: driver"
}

function Step-Driver {
    if (Test-MtkDriver) { Ok "MediaTek driver already installed." }
    else {
        if (Get-MemoryIntegrity) {
            NeedHuman "Windows memory integrity is ON and blocks the MediaTek driver (usb2ser.sys). Open Windows Security > Device security > Core isolation details, turn 'Memory integrity' OFF, then restart the PC. It can be turned back on at the end (step 'cleanup')."
        }
        $cab = Join-Path $Downloads $Known.DriverCab.Name
        if (-not (Test-Path $cab)) { Fail "Driver package missing: run 'prepare'." }
        $dir = Join-Path $Work "driver"
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        & expand.exe -F:* $cab $dir | Out-Null
        $inf = Get-ChildItem $dir -Recurse -Filter cdc-acm.inf | Select-Object -First 1
        if (-not $inf) { Fail "cdc-acm.inf not found in the driver package." }
        Human "A Windows prompt (User Account Control) asks to allow 'PnP Utility' to make changes: click Yes."
        $p = Start-Process -FilePath pnputil.exe -ArgumentList @("/add-driver", "`"$($inf.FullName)`"", "/install") -Verb RunAs -Wait -PassThru
        Say ("pnputil exit code: " + $p.ExitCode)
        if (-not (Test-MtkDriver)) { Fail "The driver was not installed (prompt refused, or blocked by Windows)." }
        Ok "MediaTek driver installed."
    }
    Set-State "done-driver" (Get-Date).ToString("s")
    Ok "driver done. Next: backup"
}

function Step-Backup {
    Assert-SingleWork
    New-Item -ItemType Directory -Force -Path $Backup | Out-Null
    $boot = Join-Path $Backup "boot-original.img"
    $rec = Join-Path $Backup "recovery-original.img"
    $s = Get-State
    if ((Test-Path $boot) -and (Test-Path $rec) -and -not $s.ContainsKey("boot-original-sha256")) {
        # Files from an earlier readback that was never verified: an incomplete one is set aside, so this run reads again.
        $p = (Get-BootImageProblem $boot "boot-original.img"), (Get-BootImageProblem $rec "recovery-original.img") | Where-Object { $_ } | Select-Object -First 1
        if ($p -and $p -match "incomplete readback|no ANDROID! header") {
            $stamp = (Get-Date).ToString("yyyyMMdd-HHmmss")
            foreach ($f in $boot, $rec) { Move-Item -Force $f "$f.bad-$stamp" }
            Fail ("$p The files were set aside (.bad-$stamp): run 'backup' again to read the robot again.")
        }
    }
    if (-not ((Test-Path $boot) -and (Test-Path $rec))) {
        Human "Switch the robot OFF with its rear switch (it can stay plugged into the mains). Unscrew the maintenance cover under the robot (small Torx). Plug the USB A-A cable into the RIGHT-HAND port marked 'Android USB' (never the other one: it can destroy the board) and into a USB-A port of the PC."
        $rb = @"
        <readback>
            <physical-readback is-physical-readback="false" />
            <readback-list>
                <readback-rom-item readback-index="0" readback-enable="true" readback-flag="NUTL_READ_PAGE_ONLY" start-address="0x0000000001d20000" readback-length="0x01000000" addr-flag="NUTL_ADDR_LOGICAL" part-id="8">$(ConvertTo-XmlText $boot)</readback-rom-item>
                <readback-rom-item readback-index="1" readback-enable="true" readback-flag="NUTL_READ_PAGE_ONLY" start-address="0x0000000002d20000" readback-length="0x01000000" addr-flag="NUTL_ADDR_LOGICAL" part-id="8">$(ConvertTo-XmlText $rec)</readback-rom-item>
            </readback-list>
        </readback>
"@
        $cfg = Write-FlashConfig "readback" $rb ""
        $code = Invoke-FlashTool $cfg "read back boot and recovery"
        if (-not ((Test-Path $boot) -and (Test-Path $rec))) {
            Fail ("Readback produced no files (exit code $code). Use the SP Flash Tool window instead: see AGENTS.md, 'GUI fallback: readback'. Save the files as $boot and $rec, then run 'backup' again.")
        }
    }
    foreach ($n in "boot", "recovery") {
        $f = Join-Path $Backup "$n-original.img"
        $p = Get-OriginalProblem $f "$n-original.img" -Recovery:($n -eq "recovery")
        if ($p) { Fail $p }
        $known = $s["$n-original-sha256"]
        if ($known -and (Sha $f) -ne $known) { Fail "$n-original.img changed since it was verified (SHA-256 differs). Put the original backup back in $Backup." }
    }
    if ((Sha $boot) -eq (Sha $rec)) { Fail "boot and recovery backups are identical: the readback went wrong." }
    if ((Get-PrefixSha $rec $Known.Twrp.Size) -eq $Known.Twrp.Sha) { Say "Note: recovery already holds TWRP (an earlier hack). That is fine: 'restore' will write it back as it is." }
    foreach ($f in $boot, $rec) { Set-ItemProperty -Path $f -Name IsReadOnly -Value $true }
    Set-State "boot-original-sha256" (Sha $boot)
    Set-State "recovery-original-sha256" (Sha $rec)
    Set-State "done-backup" (Get-Date).ToString("s")
    Ok "Backups verified (16 MiB Android boot images). Keep $Backup safe: it is the only way back."
    Human "Copy the folder $Backup to a second place (USB stick, cloud)."
    Ok "backup done. Next: flash-twrp"
}

function Step-FlashTwrp {
    Assert-Backups
    $twrp = Assert-Twrp
    $cfg = Write-DownloadConfig "flash-twrp" $twrp ""
    $code = Invoke-FlashTool $cfg "TWRP into boot"
    if ($code -ne 0) { Fail ("SP Flash Tool reported an error ($code). Use the GUI: AGENTS.md, 'GUI fallback: Download Only' with boot = $twrp only.") }
    Set-State "done-flash-twrp" (Get-Date).ToString("s")
    Human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: TWRP (a blue/black recovery screen) appears. Then plug the cable back in. (Switched on with the cable in, the robot stops on a battery screen.)"
    Ok "flash-twrp done. Next: root (with TWRP on the robot's screen)"
}

function Step-Root {
    $st = Wait-AdbState @("recovery") $WaitSeconds
    if ($st -ne "recovery") { NeedHuman "adb does not see TWRP (state: '$st'). The robot must show TWRP and the cable must be plugged in AFTER it started." }
    Assert-Platform
    Assert-Backups
    $boot = Join-Path $Backup "boot-original.img"
    $magisk = Join-Path $Downloads "Magisk-v31.0.apk"
    if (-not (Test-Path $magisk) -or (Sha $magisk) -ne $Known.Magisk.Sha) { Fail "Magisk-v31.0.apk missing or its checksum differs: run 'prepare' again." }
    # Same Magisk files, repacked (rebuilt every time from the checked APK): the old unzip of TWRP 3.0.2 cannot read the padded APK.
    $flat = Join-Path $Work "magisk-twrp.zip"
    New-MagiskFlat $magisk $flat
    $magisk = $flat
    $key = Join-Path $env:USERPROFILE ".android\adbkey.pub"
    Say (Adb shell "rm -rf /tmp/magisk /tmp/orig /tmp/twrp-root.sh")
    Say (Adb push $magisk /tmp/magisk.apk)
    Say (Adb push $boot /tmp/boot.img)
    if (Test-Path $key) { Say (Adb push $key /tmp/adbkey.pub) }
    $script = Join-Path $Repo "tools\robot\twrp-root.sh"
    Say (Adb push $script /tmp/twrp-root.sh)
    $out = Adb shell "sh /tmp/twrp-root.sh"
    Say $out
    if ($out -notmatch "== Done") { Fail "twrp-root.sh did not finish: nothing was flashed (part of /system may already be changed: ADB lines in build.prop, harmless). Read the output above, fix, and run 'root' again." }
    $patched = Join-Path $Work "boot-magisk.img"
    if (Test-Path $patched) { Remove-Item -Force $patched }
    Say (Adb pull /tmp/magisk/new-boot.img $patched)
    Test-BootImage $patched "boot-magisk.img"
    # A second run would copy build.prop as already modified: the first copy is the original one, keep it.
    $orig = Join-Path $Work "system-originals"
    if (Test-Path (Join-Path $orig "orig\build.prop")) { $orig = Join-Path $Work ("system-originals-" + (Get-Date).ToString("yyyyMMdd-HHmmss")) }
    New-Item -ItemType Directory -Force -Path $orig | Out-Null
    Say (Adb pull /tmp/orig $orig)
    Set-State "boot-magisk-sha256" (Sha $patched)
    Set-State "done-root" (Get-Date).ToString("s")
    Ok "Magisk boot image ready: $patched. Next: flash-root"
}

function Step-FlashRoot {
    if (-not (Get-State).ContainsKey("done-root")) { Fail "Run 'root' first." }
    Assert-Backups
    $patched = Join-Path $Work "boot-magisk.img"
    Test-BootImage $patched "boot-magisk.img"
    if ((Sha $patched) -ne (Get-State)["boot-magisk-sha256"]) { Fail "boot-magisk.img is not the one 'root' prepared (SHA-256 differs): run 'root' again. Nothing was written." }
    $twrp = Assert-Twrp
    $cfg = Write-DownloadConfig "flash-root" $patched $twrp
    $code = Invoke-FlashTool $cfg "Magisk boot into boot, TWRP into recovery"
    if ($code -ne 0) { Fail ("SP Flash Tool reported an error ($code). Use the GUI: AGENTS.md, 'GUI fallback: Download Only' with boot = $patched and recovery = $twrp.") }
    Set-State "done-flash-root" (Get-Date).ToString("s")
    Human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: the stock Monsieur Cuisine app starts. Then plug the cable back in."
    Ok "flash-root done. Next: android"
}

function Step-Android {
    $st = Wait-AdbState @("device", "unauthorized") $WaitSeconds
    if ($st -eq "unauthorized") { NeedHuman "The robot asks to allow USB debugging: tick 'Always allow' and tap OK on its screen." }
    if ($st -ne "device") { NeedHuman "adb does not see Android (state: '$st'). The stock app must be on screen and the cable plugged in after start-up." }
    Assert-Platform
    $magiskV = Adb shell "magisk -v"
    if ($magiskV -notmatch "MAGISK") { Fail "Magisk is not running: the boot partition is not the patched one. Check the flash-root step." }
    Ok ("Magisk " + $magiskV)
    $pkgs = Adb shell "pm list packages com.topjohnwu.magisk"
    if ($pkgs -notmatch "com.topjohnwu.magisk") {
        Say (Adb install -r (Join-Path $Downloads "Magisk-v31.0.apk"))
    }
    $id = Adb shell "su -c 'id -u'"
    if ($id -notmatch "(?m)^0$") {
        # Accès manqué ou refusé une fois : Magisk s'en souvient et ne redemande plus (retours de vador31 et Spasmojo).
        $tries = [int]((Get-State)["su-tries"]) + 1
        Set-State "su-tries" $tries
        if ($tries -ge 2) {
            Adb shell "am start -n com.topjohnwu.magisk/.ui.MainActivity" | Out-Null
            NeedHuman "Superuser access for 'Shell' was refused or missed, and Magisk remembers it. Magisk is now open on the robot: Superuser tab, find 'Shell' and revoke it (or switch it to allowed). Then run 'android' again."
        }
        NeedHuman "On the robot's screen, Magisk asks for superuser access for 'Shell': tap GRANT (Autoriser) within 10 seconds. Then run 'android' again."
    }
    Set-State "su-tries" 0
    $expected = (Get-State)["boot-magisk-sha256"]
    if ($expected) {
        $bb = "/data/adb/magisk/busybox"
        $flashed = Adb shell "su -c '$bb head -c $PartitionSize $ByName/boot | $bb sha256sum'"
        if ($flashed -match $expected) { Ok "boot partition = boot-magisk.img" }
        elseif ($flashed -match "\b[0-9a-f]{64}\b") { Fail ("The boot partition differs from boot-magisk.img (" + $flashed + "): something else was flashed. Run 'flash-root' again, or 'restore'.") }
        else { Say ("WARNING: the boot partition could not be checked (" + $flashed + ")") }
    }
    Set-State "done-android" (Get-Date).ToString("s")
    Ok "Root works (uid 0). Next: install"
}

function Step-Install {
    $apkPath = $Apk
    if ($apkPath -eq "") {
        $latest = $ApkPatterns | ForEach-Object { Get-ChildItem $Downloads -Filter $_ -ErrorAction SilentlyContinue } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if ($latest) { $apkPath = $latest.FullName }
        if ($apkPath -eq "") { Fail "No Bae APK: run 'prepare' (downloads the latest release) or pass -Apk <file>." }
        $p = Get-DownloadedApkProblem $apkPath
        if ($p) { Fail $p }
        if ("$((Get-State)["apk-sha256-" + (Split-Path -Leaf $apkPath)])".StartsWith("nosums:")) { Say "WARNING: its release publishes no SHA256SUMS: this APK was not checked before installing (Android still checks its signature)." }
    }
    if ($apkPath -eq "" -or -not (Test-Path $apkPath)) { Fail "No Bae APK: run 'prepare' (downloads the latest release) or pass -Apk <file>." }
    $adb = Get-Adb
    if ($Ip -ne "") { [void](Adb connect "${Ip}:5555") }
    $st = Get-AdbState
    if ($st -ne "device") { NeedHuman "adb does not see Android (state: '$st'). The robot must be started, cable plugged in after start-up (or -Ip for Wi-Fi)." }
    $env:Path = (Split-Path $adb) + ";" + $env:Path
    Push-Location $Repo
    try {
        & (Join-Path $Repo "tools\install-robot.ps1") -Apk $apkPath -Serial $script:AdbSerial -Adb $adb
        $code = $LASTEXITCODE
    } finally { Pop-Location }
    if ($code -ne 0) { Fail "install-robot.ps1 failed (exit code $code): read the lines above." }
    $ver = Adb shell "dumpsys package app.toque | grep versionName"
    if ($ver -notmatch "versionName") { Fail "Toque is not installed." }
    # The installed APK is the one given (an older version already there would also show a versionName).
    $pm = [regex]::Match((Adb shell "pm path app.toque"), "package:(\S+)")
    $onRobot = if ($pm.Success) { Adb shell "su -c '/data/adb/magisk/busybox sha256sum $($pm.Groups[1].Value)'" } else { "" }
    $hash = [regex]::Match($onRobot, "\b[0-9a-f]{64}\b")
    if (-not $hash.Success) { Say "WARNING: the APK on the robot could not be checked ($onRobot)." }
    elseif ($hash.Value -ne (Sha $apkPath)) { Fail "The APK on the robot is not the one just installed ($apkPath): the installation did not go through." }
    Set-State "done-install" (Get-Date).ToString("s")
    Ok ("Toque installed: " + $ver.Trim())
    Human "On the robot, EMPTY bowl, lid closed, hand near the main switch: Toque > Settings > Advanced > Machine > Real machine > Apply. The badge at the top right must show 'Ready' ('Prete' in French). Then try Manual cooking: 10 s, speed 2."
    Ok "install done. Next: wifi (optional)"
}

# ADB over Wi-Fi stays on after restarts (persist.adb.tcp.port). That is only acceptable when adbd asks
# every new computer to be authorized on the robot's screen (ro.adb.secure=1): otherwise any device of
# the home network gets a shell, and a root shell through Magisk. What is wrong with the value read, or $null.
function Get-AdbSecureProblem([string]$value) {
    $v = "$value".Trim()
    if ($v -eq "1") { return $null }
    return "this robot reports ro.adb.secure='$v', not 1: its adb does not ask for the computer's authorization, so over Wi-Fi any device of the home network would get a root shell on it. ADB over Wi-Fi is refused on this robot; keep the USB cable for maintenance. If it was already switched on, switch it off: adb shell `"su -c 'setprop persist.adb.tcp.port 0'`", then restart the robot."
}

function Step-Wifi {
    $known = (Get-State)["robot-ip"]
    if ($known -and -not (Get-State).ContainsKey("done-wifi")) { $known = $null }
    if ($known -and (Adb connect "${known}:5555") -match "connected" -and (Adb -s "${known}:5555" shell "su -c 'id -u'") -match "(?m)^0$") {
        $p = Get-AdbSecureProblem (Adb -s "${known}:5555" shell "getprop ro.adb.secure")
        if ($p) { Fail $p }
        Ok "ADB over Wi-Fi already works: ${known}:5555 (ro.adb.secure=1: every new computer is authorized on the robot's screen)."
        return
    }
    $st = Get-AdbState
    if ($st -ne "device") { NeedHuman "Connect the robot with the USB cable (Android started), then run 'wifi' again." }
    if ($script:AdbSerial -match ":") { NeedHuman "The robot is reached over Wi-Fi only: plug the USB cable in (Android started), then run 'wifi' again." }
    $p = Get-AdbSecureProblem (Adb shell "getprop ro.adb.secure")
    if ($p) { Fail $p }
    $addr = Adb shell "ip -f inet addr show wlan0"
    $m = [regex]::Match($addr, "inet (\d+\.\d+\.\d+\.\d+)")
    if (-not $m.Success) {
        NeedHuman "The robot is not on Wi-Fi. In Toque, tap the clock at the top right 5 times quickly to open the Android settings, join the home Wi-Fi, come back with the 'Back to Toque' button."
    }
    $robotIp = $m.Groups[1].Value
    Say (Adb shell "su -c 'setprop persist.adb.tcp.port 5555'")
    Say (Adb tcpip 5555)
    Start-Sleep -Seconds 5
    Say (Adb connect "${robotIp}:5555")
    $check = Adb -s "${robotIp}:5555" shell "su -c 'id -u'"
    if ($check -notmatch "(?m)^0$") { Fail "Wi-Fi adb does not answer as root yet: unplug and replug the cable, then run 'wifi' again." }
    Set-State "robot-ip" $robotIp
    Set-State "done-wifi" (Get-Date).ToString("s")
    Ok ("ADB over Wi-Fi: ${robotIp}:5555 (kept after restarts; ro.adb.secure=1, so every new computer must be authorized on the robot's screen). Home network only: never forward port 5555 on the router.")
    Human "The cable is no longer needed: screw the maintenance cover back on."
}

function Step-Cleanup {
    $out = pnputil /enum-drivers | Out-String
    $blocks = $out -split "(\r?\n){2,}"
    $published = @()
    foreach ($b in $blocks) {
        if ($b -match "cdc-acm\.inf") {
            $m = [regex]::Match($b, "(oem\d+\.inf)")
            if ($m.Success) { $published += $m.Groups[1].Value }
        }
    }
    foreach ($oem in $published) {
        Human "A Windows prompt (User Account Control) asks to allow 'PnP Utility': click Yes."
        Start-Process -FilePath pnputil.exe -ArgumentList @("/delete-driver", $oem, "/uninstall", "/force") -Verb RunAs -Wait | Out-Null
        Say ("Removed driver " + $oem)
    }
    Human "You can turn Windows memory integrity back on: Windows Security > Device security > Core isolation details > Memory integrity ON, then restart."
    Set-State "done-cleanup" (Get-Date).ToString("s")
}

# The robot as adb sees it (TWRP or Android) must be the Connect's MT6580.
# "ok" (MT6580), "unknown" (no platform name in the answer: adb error, empty prop) or the other platform's name.
function Get-PlatformVerdict([string]$output) {
    $names = @(($output -split "`r?`n") | ForEach-Object { $_.Trim().ToLowerInvariant() } | Where-Object { $_ -match "^[a-z0-9_.-]+$" })
    if ($names.Count -eq 0) { return "unknown" }
    if ($names -contains "mt6580") { return "ok" }
    return $names[0]
}

# What is wrong with that platform verdict, or $null ("ok" and "unknown" are not failures).
function Get-PlatformProblem([string]$verdict) {
    if ($verdict -eq "ok" -or $verdict -eq "unknown") { return $null }
    $smart = if ($verdict -eq "mt8167") { " That is the platform of the Monsieur Cuisine Smart SKMS 1200 A1." } else { "" }
    return "This robot reports the platform '$verdict', not the MT6580 of the Monsieur Cuisine Connect SKMC 1200.$smart " + $SmartPointer
}

function Assert-Platform {
    $out = Adb shell "getprop ro.board.platform; getprop ro.hardware"
    $v = Get-PlatformVerdict $out
    if ($v -eq "unknown") { Say ("WARNING: the robot did not report its platform (" + $out.Trim() + ")."); return }
    $p = Get-PlatformProblem $v
    if ($p) { Fail $p }
}

# Undo: the original boot and recovery go back into the robot (stock firmware, no root, no TWRP).
function Step-Restore {
    Assert-Backups
    $s = Get-State
    if ($s.ContainsKey("done-install") -and -not $s.ContainsKey("toque-removed") -and -not $KeepApp) {
        # While root is still there: give the motor back to the stock app (Toque disabled its service) and remove Toque.
        $st = Get-AdbState
        if ($st -ne "device") { NeedHuman "Before writing the original boot back, Toque must be removed while the robot is still rooted: switch the robot on, plug the cable in once the screen is up, then run 'restore' again. (Robot unreachable for good: run 'restore -KeepApp'; the stock motor service then stays disabled.)" }
        if ((Adb shell "su -c 'id -u'") -notmatch "(?m)^0$") { NeedHuman "On the robot's screen, Magisk asks for superuser access for 'Shell': tap GRANT within 10 seconds, then run 'restore' again." }
        $out = Adb push (Join-Path $Repo "tools\robot\restore.sh") /data/local/tmp/toque-restore.sh
        if ($LASTEXITCODE -ne 0) { Fail ("cannot copy restore.sh to the robot (" + $out + "): nothing was changed and nothing was written. Run 'restore' again.") }
        # The stock package is passed explicitly: this wizard only ever runs on a Connect (its
        # backups were verified as Connect boot images), and restore.sh never guesses the model.
        # Its result is READ (Android 6's adb shell does not return the remote exit code): the stock motor
        # service lives in /data, so writing the original boot back would not re-enable it, and once the
        # robot is unrooted nothing could. A failure stops here, Toque still installed, nothing flashed.
        $out = Adb shell "su -c 'sh /data/local/tmp/toque-restore.sh de.silpion.mc2; echo exit=`$?'"
        Say $out
        if ($out -notmatch "(?m)exit=0\s*$") { Fail "restore.sh did not give the motor back to the stock app (see above): Toque was NOT removed and nothing was written to the robot. Writing the original boot now would leave a stock app unable to cook, with no root left to repair it. Fix the cause, then run 'restore' again." }
        # What Bae left in Magisk (silent-root policy and boot scripts), before the uninstall deletes its uid.
        $out = Adb shell ("su -c '" + (Get-UninstallCleanup) + "'")
        if ($out -notmatch "cleaned") { Fail ("cannot remove Bae's Magisk policy and boot scripts (" + $out + "): Toque was NOT removed and nothing was written. Run 'restore' again.") }
        $out = Adb uninstall app.toque
        Say $out
        if ($out -notmatch "Success" -and (Adb shell "pm path app.toque") -match "package:") { Fail ("adb uninstall app.toque did not succeed (" + $out + "): nothing was written. Run 'restore' again.") }
        Set-State "toque-removed" (Get-Date).ToString("s")
        Ok "Stock motor service enabled again, Toque removed."
    }
    $boot = Join-Path $Backup "boot-original.img"
    $rec = Join-Path $Backup "recovery-original.img"
    $cfg = Write-DownloadConfig "restore" $boot $rec
    $code = Invoke-FlashTool $cfg "original boot and recovery back into the robot"
    if ($code -ne 0) { Fail ("SP Flash Tool reported an error ($code). Use the GUI: AGENTS.md, 'GUI fallback: Download Only' with boot = $boot and recovery = $rec.") }
    Remove-State @("done-flash-twrp", "done-root", "done-flash-root", "done-android", "done-install", "done-wifi", "boot-magisk-sha256", "toque-removed")
    Set-State "restored" (Get-Date).ToString("s")
    Human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: the stock Monsieur Cuisine app starts, without root and without TWRP."
    Ok "restore done: original boot and recovery are back. (/system keeps the ADB lines added to build.prop; the robot works as before.)"
}

# Dot-sourcing (". toque-setup.ps1") only loads the functions, for tests.
if ($MyInvocation.InvocationName -eq ".") { return }
# Any unexpected error (download in 404, damaged zip...) ends as a STOP, exit code 2, in the log too.
try {
    New-Item -ItemType Directory -Force -Path $Work | Out-Null
    # One step at a time per work folder: the wizard (whose step goes on in the background if its window is
    # closed) and a command line must never drive SP Flash Tool or adb together. The lock is an open file
    # handle, released by Windows when this process ends, however it ends: no stale lock after a crash.
    if ($Step -ne "status") {
        try { $script:Lock = [IO.File]::Open((Join-Path $Work "setup.lock"), "OpenOrCreate", "ReadWrite", "None") }
        catch { Fail "Another step is already running in $Work (the install wizard, perhaps with its window closed, or another window). Wait for it to end, then run this step again: a step waiting for the robot under SP Flash Tool (backup, flash-twrp, flash-root, restore) gives up after one hour at most. If no step can be running any more, end the hidden powershell.exe in the Task Manager or restart the PC: the lock goes with its process." }
    }
    switch ($Step) {
        "status" { Step-Status }
        "prepare" { Step-Prepare }
        "driver" { Step-Driver }
        "backup" { Step-Backup }
        "flash-twrp" { Step-FlashTwrp }
        "root" { Step-Root }
        "flash-root" { Step-FlashRoot }
        "android" { Step-Android }
        "install" { Step-Install }
        "wifi" { Step-Wifi }
        "cleanup" { Step-Cleanup }
        "restore" { Step-Restore }
    }
} catch {
    Fail ("unexpected error in step '$Step': " + $_.Exception.Message + " (" + $_.InvocationInfo.PositionMessage.Split("`n")[0].Trim() + ")")
}
