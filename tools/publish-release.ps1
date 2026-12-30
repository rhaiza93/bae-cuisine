# Publishes a Bae best bae cuisine release on GitHub from the PC (the same thing .github/workflows/release.yml does
# when GitHub Actions is available): tag vX.Y.Z, release notes from the commits, BaeCuisine-X.Y.Z.apk and
# SHA256SUMS attached. Robots then find it in Settings > Updates; toque-setup.ps1 -Step prepare and
# tools/install-robot.sh download the latest one when they are given no APK, and check it against that SHA256SUMS.
#
#   powershell -ExecutionPolicy Bypass -File tools\publish-release.ps1 -Apk app\build\outputs\apk\release\app-release.apk
#       [-Repo owner/name] [-CertificatAttendu <SHA256 of the signing certificate>]
#
# The certificate printed by keytool goes into the release notes, like release.yml does: whoever downloads the APK
# can compare it with the one of the APK installed on the robot.
#
# Token: $env:GH_TOKEN, else $env:GITHUB_TOKEN, else "gh auth token", else the github.com
# credential already stored for git (Git Credential Manager). It is never printed.
param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [string]$Repo = "rhaiza93/bae-cuisine",
    # When given, the APK's certificate must be exactly this one (colon-separated SHA-256, as keytool prints it).
    [string]$CertificatAttendu = ""
)
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$Apk = (Resolve-Path $Apk).Path
Set-Location $root

function Get-Token {
    if ($env:GH_TOKEN) { return $env:GH_TOKEN }
    if ($env:GITHUB_TOKEN) { return $env:GITHUB_TOKEN }
    $gh = Get-Command gh -ErrorAction SilentlyContinue
    if ($gh) {
        $t = (& gh auth token 2>$null | Out-String).Trim()
        if ($t) { return $t }
    }
    $cred = "protocol=https`nhost=github.com`n`n" | git credential fill 2>$null
    $line = $cred | Where-Object { $_ -like "password=*" } | Select-Object -First 1
    if ($line) { return $line.Substring(9) }
    throw "No GitHub token found (GH_TOKEN, gh, or git credentials)."
}

function Get-Keytool {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\keytool.exe"))) { return (Join-Path $env:JAVA_HOME "bin\keytool.exe") }
    $jdk = Get-ChildItem -Directory -Path (Join-Path $env:USERPROFILE "Android") -Filter "jdk-17*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk -and (Test-Path (Join-Path $jdk.FullName "bin\keytool.exe"))) { return (Join-Path $jdk.FullName "bin\keytool.exe") }
    $k = Get-Command keytool -ErrorAction SilentlyContinue
    if ($k) { return $k.Source }
    throw "keytool not found (JAVA_HOME, %USERPROFILE%\Android\jdk-17*, or PATH): the APK's certificate cannot be checked."
}

$version = ([regex]::Match((Get-Content "app\build.gradle.kts" -Raw), 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value
if (-not $version) { throw "versionName not found in app\build.gradle.kts" }
$tag = "v$version"
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }

# The signing certificate, checked BEFORE anything is published.
$printed = (& cmd /c "`"$(Get-Keytool)`" -printcert -jarfile `"$Apk`" 2>nul") -join "`n"
$m = [regex]::Match($printed, 'SHA ?256:\s*([0-9A-F:]{95})')
if (-not $m.Success) { throw "The APK's signing certificate cannot be read: is it signed?" }
$cert = $m.Groups[1].Value
if ($CertificatAttendu -and $cert -ne $CertificatAttendu.ToUpperInvariant()) { throw "The APK is signed with $cert, not with the expected $CertificatAttendu." }
Write-Host "Signing certificate: $cert"

$name = "BaeCuisine-$version.apk"
$sums = Join-Path ([IO.Path]::GetTempPath()) ("SHA256SUMS-" + [Guid]::NewGuid().ToString("N").Substring(0, 8))
# Same format as sha256sum (release.yml): "<hash>  <file>", LF line ends.
[IO.File]::WriteAllText($sums, ((Get-FileHash -Algorithm SHA256 $Apk).Hash.ToLowerInvariant() + "  " + $name + "`n"))

$token = Get-Token
$h = @{ Authorization = "Bearer $token"; Accept = "application/vnd.github+json"; "User-Agent" = "bae-publish"; "X-GitHub-Api-Version" = "2022-11-28" }
$api = "https://api.github.com/repos/$Repo"

$release = $null
try { $release = Invoke-RestMethod -Uri "$api/releases/tags/$tag" -Headers $h } catch {}
if (-not $release) {
    $prev = $null
    try { $prev = (Invoke-RestMethod -Uri "$api/releases/latest" -Headers $h).tag_name } catch {}
    git fetch --tags --quiet 2>$null | Out-Null
    $range = "HEAD~10..HEAD"
    if ($prev) {
        git rev-parse -q --verify "refs/tags/$prev" 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $range = "$prev..HEAD" }
    }
    $notes = (git log --no-merges --pretty="- %s" $range | Out-String).Trim() + "`n`nCertificat de signature : $cert"
    $sha = (git rev-parse HEAD).Trim()
    $body = @{ tag_name = $tag; target_commitish = $sha; name = "Bae best bae cuisine $version"; body = $notes } | ConvertTo-Json
    $release = Invoke-RestMethod -Method Post -Uri "$api/releases" -Headers $h -Body ([Text.Encoding]::UTF8.GetBytes($body)) -ContentType "application/json; charset=utf-8"
    Write-Host "Release $tag created."
} else {
    Write-Host "Release $tag already exists."
}

# SHA256SUMS describes the APK attached by THIS run: if an APK was already there, it is left alone, and no
# SHA256SUMS computed from a possibly different local file is added next to it.
$apkThere = [bool]($release.assets | Where-Object { $_.name -eq $name })
foreach ($a in @(@{ Name = $name; File = $Apk; Type = "application/vnd.android.package-archive" }, @{ Name = "SHA256SUMS"; File = $sums; Type = "text/plain" })) {
    if ($a.Name -eq "SHA256SUMS" -and $apkThere) { Write-Host "SHA256SUMS not added: $name was already attached before this run."; continue }
    if (-not ($release.assets | Where-Object { $_.name -eq $a.Name })) {
        $upload = "https://uploads.github.com/repos/$Repo/releases/$($release.id)/assets?name=$($a.Name)"
        Invoke-RestMethod -Method Post -Uri $upload -Headers $h -InFile $a.File -ContentType $a.Type | Out-Null
        Write-Host "$($a.Name) attached."
    } else {
        Write-Host "$($a.Name) already attached: left as it is."
    }
}
Remove-Item -Force $sums -ErrorAction SilentlyContinue
Write-Host ("https://github.com/$Repo/releases/tag/$tag")
