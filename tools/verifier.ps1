# Vérification locale en une commande, avant de proposer un changement : tests core et app, lint Android, APK
# release, syntaxe des .js et des .sh, tests PowerShell des outils. Sort avec le code 1 si quelque chose casse.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\verifier.ps1
#   options : -SansLint (plus rapide, environ 2 minutes de moins), -ToutRelancer (--rerun-tasks : refait tout)
# Ne touche ni au robot ni à adb. Les mêmes contrôles tournent sur chaque pull request (.github/workflows/tests.yml),
# avec un APK debug.
param(
    [switch]$SansLint,
    [switch]$ToutRelancer
)
$ErrorActionPreference = "Stop"
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch {}
$Root = Split-Path -Parent $PSScriptRoot
$script:echecs = New-Object System.Collections.Generic.List[string]

function Titre([string]$t) { Write-Host ""; Write-Host "== $t" -ForegroundColor Cyan }
function Echec([string]$t) { $script:echecs.Add($t); Write-Host "ÉCHEC : $t" -ForegroundColor Red }

# --- JDK 17 : celui de JAVA_HOME s'il convient, sinon %USERPROFILE%\Android\jdk-17*
function Find-Jdk {
    $candidats = @()
    if ($env:JAVA_HOME) { $candidats += $env:JAVA_HOME }
    $candidats += @(Get-ChildItem -Directory -Path (Join-Path $env:USERPROFILE "Android") -Filter "jdk-17*" -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | ForEach-Object { $_.FullName })
    foreach ($c in $candidats) {
        $java = Join-Path $c "bin\java.exe"
        if (-not (Test-Path $java)) { continue }
        $v = (& cmd /c "`"$java`" -version 2>&1") -join " "
        if ($v -match 'version "(\d+)') { if ([int]$Matches[1] -ge 17) { return $c } }
    }
    return $null
}

$jdk = Find-Jdk
if (-not $jdk) {
    Write-Host "ÉCHEC : aucun JDK 17 trouvé (JAVA_HOME, ou %USERPROFILE%\Android\jdk-17*)." -ForegroundColor Red
    exit 1
}
$env:JAVA_HOME = $jdk
Write-Host "JDK : $jdk"

# --- Gradle : tests, lint, APK release
Titre "Gradle"
$taches = @(":core:test", ":app:testDebugUnitTest")
if (-not $SansLint) { $taches += ":app:lintDebug" }
$taches += ":app:assembleRelease"
$options = @("--console=plain", "--continue")
if ($ToutRelancer) { $options += "--rerun-tasks" }
Push-Location $Root
try {
    & (Join-Path $Root "gradlew.bat") @taches @options
    if ($LASTEXITCODE -ne 0) { Echec "Gradle ($($taches -join ' ')) : code $LASTEXITCODE" }
} finally { Pop-Location }

# Résumé des tests JUnit (rapports XML de Gradle)
function Resume-Tests([string]$dossier, [string]$nom) {
    $d = Join-Path $Root $dossier
    if (-not (Test-Path $d)) { Write-Host "$nom : aucun rapport"; return }
    $n = 0; $f = 0; $e = 0; $s = 0
    foreach ($x in Get-ChildItem $d -Filter "TEST-*.xml") {
        $suite = ([xml](Get-Content -Raw -Encoding UTF8 $x.FullName)).testsuite
        $n += [int]$suite.tests; $f += [int]$suite.failures; $e += [int]$suite.errors; $s += [int]$suite.skipped
    }
    Write-Host ("{0} : {1} tests, {2} échec(s), {3} erreur(s), {4} ignoré(s)" -f $nom, $n, $f, $e, $s)
}
Resume-Tests "core\build\test-results\test" "core"
Resume-Tests "app\build\test-results\testDebugUnitTest" "app"

if (-not $SansLint) {
    $rapport = Join-Path $Root "app\build\reports\lint-results-debug.xml"
    if (Test-Path $rapport) {
        $issues = @(([xml](Get-Content -Raw -Encoding UTF8 $rapport)).issues.issue)
        $err = @($issues | Where-Object { $_.severity -match "Error|Fatal" }).Count
        $warn = @($issues | Where-Object { $_.severity -eq "Warning" }).Count
        Write-Host ("lint : {0} erreur(s), {1} avertissement(s)" -f $err, $warn)
    }
}

# Certificat de l'APK release, pour information : sur ce dépôt il est celui de la clé publique du projet
# (app/signature/toque.p12), et une mise à jour ne s'installe que par-dessus une Bae signée par la même clé.
$apk = Join-Path $Root "app\build\outputs\apk\release\app-release.apk"
if (Test-Path $apk) {
    $cert = (& cmd /c "`"$(Join-Path $jdk "bin\keytool.exe")`" -printcert -jarfile `"$apk`" 2>nul") -join "`n"
    if ($cert -match 'SHA ?256:\s*([0-9A-F:]+)') { Write-Host "APK release signé, certificat SHA256 : $($Matches[1])" }
    else { Echec "APK release : certificat illisible" }
}

# --- Syntaxe des .js (page du téléphone, outils du simulateur)
Titre "JavaScript"
$node = Get-Command node -ErrorAction SilentlyContinue
if (-not $node) {
    Write-Host "node introuvable : vérification des .js ignorée." -ForegroundColor Yellow
} else {
    $js = @(Get-ChildItem (Join-Path $Root "app\src\main\assets\web") -Filter "*.js") + @(Get-ChildItem (Join-Path $Root "tools\web-dev") -Filter "*.js")
    $mauvais = 0
    foreach ($f in $js) {
        & $node.Source --check $f.FullName
        if ($LASTEXITCODE -ne 0) { $mauvais++; Echec "node --check $($f.Name)" }
    }
    Write-Host ("{0} fichier(s) .js vérifié(s), {1} en erreur" -f $js.Count, $mauvais)
}

# --- Syntaxe des scripts shell (robot, Linux/macOS) : sh -n, sans rien exécuter
Titre "Scripts shell"
$sh = Get-Command sh -ErrorAction SilentlyContinue
if (-not $sh) {
    # Git pour Windows sans Git Bash dans le PATH : son sh.exe est à côté (…\Git\cmd\git.exe → …\Git\bin\sh.exe)
    $git = Get-Command git -ErrorAction SilentlyContinue
    if ($git) {
        $candidat = Join-Path (Split-Path (Split-Path $git.Source)) "bin\sh.exe"
        if (Test-Path $candidat) { $sh = Get-Command $candidat }
    }
}
if (-not $sh) {
    Write-Host "sh introuvable (Git Bash) : vérification des .sh ignorée." -ForegroundColor Yellow
} else {
    $scripts = @(Get-ChildItem (Join-Path $Root "tools") -Filter "*.sh") + @(Get-ChildItem (Join-Path $Root "tools\robot") -Filter "*.sh" -ErrorAction SilentlyContinue)
    $mauvais = 0
    foreach ($f in $scripts) {
        & $sh.Source -n ($f.FullName -replace "\\", "/")
        if ($LASTEXITCODE -ne 0) { $mauvais++; Echec "sh -n $($f.Name)" }
    }
    Write-Host ("{0} script(s) .sh vérifié(s), {1} en erreur" -f $scripts.Count, $mauvais)
}

# --- Tests PowerShell des outils (sans robot ni adb) : chaque tools\**\*.tests.ps1
Titre "Tests PowerShell"
$tests = @(Get-ChildItem (Join-Path $Root "tools") -Recurse -Filter "*.tests.ps1")
foreach ($t in $tests) {
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $t.FullName
    if ($LASTEXITCODE -ne 0) { Echec "$($t.FullName.Substring($Root.Length + 1)) : code $LASTEXITCODE" }
}
Write-Host ("{0} fichier(s) de tests PowerShell lancé(s)" -f $tests.Count)

Write-Host ""
if ($script:echecs.Count -gt 0) {
    Write-Host ("VÉRIFICATION ÉCHOUÉE ({0}) :" -f $script:echecs.Count) -ForegroundColor Red
    foreach ($e in $script:echecs) { Write-Host "  - $e" -ForegroundColor Red }
    exit 1
}
Write-Host "VÉRIFICATION RÉUSSIE" -ForegroundColor Green
exit 0
