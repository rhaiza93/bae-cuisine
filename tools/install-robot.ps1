# Installs Bae (package app.toque) on a rooted Monsieur Cuisine, Connect or Smart, reachable by adb.
# Usage: powershell -ExecutionPolicy Bypass -File tools\install-robot.ps1 [-Apk path.apk] [-Ip 192.168.1.x] [-Serial adb-serial]
# Default APK: the release build (the one AGENTS.md and the in-app update talk about), not the debug one.
# Exit code 0 when everything went through, 1 otherwise (each failure is printed).
param(
    [string]$Apk = "app\build\outputs\apk\release\app-release.apk",
    [string]$Ip = "",
    [string]$Serial = "",
    # adb to use (toque-setup.ps1 gives its own: a second adb version would restart the server and add noise)
    [string]$Adb = ""
)
$ErrorActionPreference = "Stop"
$adb = $Adb
if ($adb -eq "" -or -not (Test-Path $adb)) {
    $adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $adb)) { $adb = "adb" }
}
if (-not (Test-Path $Apk)) { Write-Host "APK not found: $Apk (build it: gradlew :app:assembleRelease, or pass -Apk <file>)"; exit 1 }
if ($Ip -ne "") {
    & $adb connect "${Ip}:5555" | Out-Host
    if ($Serial -eq "") { $Serial = "${Ip}:5555" }
}
# Always one target: with the robot seen over USB and Wi-Fi, or a phone plugged in, adb would refuse.
# Without -Ip/-Serial, the only adb device ready; several: refuse rather than pick one.
if ($Serial -eq "") {
    $ready = @((& { $ErrorActionPreference = "Continue"; & $adb devices 2>$null }) | Where-Object { $_ -match "^(\S+)\tdevice\s*$" } | ForEach-Object { ($_ -split "\t")[0] })
    if ($ready.Count -gt 1) { Write-Host ("FAILED: several adb devices are connected (" + ($ready -join ", ") + "): name the robot with -Ip <IP> or -Serial <serial>."); exit 1 }
    if ($ready.Count -eq 1) { $Serial = $ready[0] }
}
$target = @()
if ($Serial -ne "") { $target = @("-s", $Serial) }

# Runs adb on the target; returns its output (stdout + stderr) and keeps the exit code in $LASTEXITCODE.
function Invoke-Adb {
    $ErrorActionPreference = "Continue"   # adb writes progress on stderr: not an error
    $out = & $adb @target @args 2>&1 | ForEach-Object { "$_" } | Out-String
    return $out.Trim()
}
function Stop-Install([string]$why) { Write-Host "FAILED: $why"; exit 1 }

$root = Invoke-Adb shell "su -c 'id -u'"
if ($root -notmatch "(?m)^0$") { Stop-Install "no root access ($root): install Magisk first (see docs\INSTALLATION.md), or pass -Serial / -Ip if several devices are connected." }

Write-Host "Installing Bae..."
$out = Invoke-Adb install -r $Apk
Write-Host $out
if ($LASTEXITCODE -ne 0 -or $out -notmatch "Success") { Stop-Install "adb install did not succeed." }
# Android relance l'appli aussitot apres `adb install` -- ecran d'accueil, service, activite en cours --
# et elle repart alors sous le filtre `quicken` que l'installation vient de poser, donc AVANT la
# recompilation ci-dessous. C'est ce premier demarrage qui plante, une fois : trois plantages ainsi
# releves sur le robot de reference le 27/12, chacun au premier ecran construit apres une installation,
# chaque fois une constante de texte lue `null` (Ui.text, SettingsScreen.Page, JobSpec). On coupe cette
# relance, pour que le seul demarrage soit celui que ce script declenche a la fin, sur du code natif.
$null = Invoke-Adb shell "am force-stop app.toque"
foreach ($f in @(@("tools\robot\restore.sh", "/data/local/tmp/toque-restore.sh"), @("tools\robot\setup-root.sh", "/data/local/tmp/toque-setup-root.sh"), @("tools\robot\bae-root.sh", "/data/local/tmp/bae-root.sh"), @("tools\robot\set-home.sh", "/data/local/tmp/bae-set-home.sh"), @("tools\robot\adbd-veilleur.sh", "/data/local/tmp/adbd-veilleur.sh"))) {
    $out = Invoke-Adb push $f[0] $f[1]
    if ($LASTEXITCODE -ne 0) { Stop-Install ("cannot copy " + $f[0] + " to the robot: " + $out) }
}
# Compilation native. Android 8.1 installe avec le filtre `quicken` (pm.dexopt.install) et, sous ce
# filtre, l'interpreteur du MT8167 rend `null` pour des constantes de texte pourtant presentes dans le
# dex : mesure sur le robot, l'ecran Reglages plante sous `quicken` et s'ouvre sous `speed`, meme APK.
# Chaque `adb install` repart du filtre d'installation, donc cette etape suit chaque installation.
# L'etape est SAUTEE en deca d'Android 7 (API 24) : avant, `cmd package compile` et le filtre par
# operation n'existent pas et tout est deja compile en natif a l'installation. C'est la meme borne que
# app.toque.core.update.DexFilter.SDK_MIN, et c'est pourquoi un Connect dont la version se lit ne voit
# ni l'etape ni un avertissement a son sujet : il n'a rien a corriger.
# Pas de cast [int] : Invoke-Adb fusionne stderr, et une ligne de bruit d'adb ou de l'editeur de liens
# ferait lever le cast sous $ErrorActionPreference = "Stop" -- donc avorter le script APRES l'installation
# de l'APK mais AVANT setup-root.sh, sur l'un comme sur l'autre robot. On cherche la ligne numerique.
# SDK illisible => on TENTE la recompilation. Le silence est le seul resultat vraiment mauvais : un Smart
# saute l'etape et plante ecran par ecran, sans un mot. Tenter coute 13 s sur un Smart, rien sur un
# Connect (le sous-ordre y est inconnu), et le message ci-dessous dit alors pourquoi il s'affiche.
$sdkText = Invoke-Adb shell "getprop ro.build.version.sdk"
$sdkRead = [regex]::Match($sdkText, '(?m)^\s*(\d+)\s*$')
$sdk = if ($sdkRead.Success) { [int]$sdkRead.Groups[1].Value } else { -1 }
if (-not $sdkRead.Success) { Write-Host "NOTE: could not read the robot's Android version ($sdkText); trying native compilation anyway." }
if (-not $sdkRead.Success -or $sdk -ge 24) {
    $out = Invoke-Adb shell "cmd package compile -f -m speed app.toque"
    # Filtre sur le robot : le vidage entier fait des milliers de lignes, inutile de le traverser en adb.
    $filter = Invoke-Adb shell "dumpsys package app.toque | grep compilation_filter"
    if ($filter -match "compilation_filter=speed\]") {   # pas speed-profile : il laisse quickene tout ce qui n'est pas profile
        Write-Host "Compiled to native code (compilation_filter=speed)."
    } else {
        Write-Host "WARNING: could not force native compilation ($out). On this robot the app may crash when"
        Write-Host "         a screen opens; run: adb shell cmd package compile -f -m speed app.toque"
    }
}
$out = Invoke-Adb shell "su -c 'sh /data/local/tmp/toque-setup-root.sh; echo exit=`$?'"
Write-Host $out
if ($out -notmatch "exit=0") { Stop-Install "setup-root.sh failed on the robot (Magisk policy or busybox for Toque, see the ERROR line above)." }
# Magisk forgets app permissions at every boot on this Android 6: bae-root.sh gives root back to app.toque only.
$out = Invoke-Adb shell "su -c 'mkdir -p /data/adb/service.d && cp /data/local/tmp/bae-root.sh /data/adb/service.d/bae-root.sh && chmod 755 /data/adb/service.d/bae-root.sh && echo installed'"
if ($out -notmatch "installed") { Stop-Install ("cannot install bae-root.sh: " + $out) }
# bae-root.sh gives root only to the certificate recorded in /data/adb/bae-cert. The APK installed here is the
# owner's choice, and may carry another key than the recorded one (after an `adb uninstall`, or a change of key):
# the record is cleared, and Bae writes its own back at its next start (RootCert, once bae-root.sh reads it alike).
# Not compared first: packages.xml, where the robot reads the installed certificate, may be written by Android
# some seconds after the install, so a comparison made now could read the previous one.
$out = Invoke-Adb shell "su -c 'rm -f /data/adb/bae-cert && echo cleared'"
if ($out -notmatch "cleared") { Stop-Install ("cannot clear /data/adb/bae-cert (the certificate bae-root.sh expects): " + $out) }
# Home screen. Installing Bae adds a second app declaring category.HOME, so the robot would stop at
# boot on the "which home app?" chooser. This script does NOT make Bae the home app: a home app that
# has never once started is how a robot with no Home, Back or Recents button becomes unusable. It
# only makes sure the robot still boots the way it did before, on the stock app; Bae is offered as
# the home app from inside Bae, in Settings > Advanced > Startup, once it has actually run.
. (Join-Path $PSScriptRoot "robot-model.ps1")   # functions only: never overwrites $adb, $target, $Apk…
$props = (Invoke-Adb shell "getprop ro.product.model; getprop ro.board.platform; getprop ro.hardware") -split "`r?`n" |
    ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" }
$stock = if ($props.Count -ge 3) { Get-StockPackage $props[0] $props[1] $props[2] } else { $null }
# The Connect runs Android 6, which has no `cmd package set-home-activity`: the Startup section of
# Bae cannot work there and must not be advertised to a Connect owner. Read once, used twice.
$canSetHome = ($stock -ne "de.silpion.mc2")
$homeApp = Invoke-Adb shell "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
if ($homeApp -match "ResolverActivity") {
    if ($stock) {
        $arg = ($stock + " " + (Get-StockHomeActivity $stock)).Trim()
        Write-Host (Invoke-Adb shell "su -c 'sh /data/local/tmp/bae-set-home.sh $arg'")
    } else {
        Write-Host "WARNING: this robot is neither recognised as a Connect nor as a Smart, and no home app is chosen: at the next restart it will ask 'which home app?'. Choose the stock app there, then set the startup from inside Bae."
    }
}
# Et une seconde fois juste avant le demarrage voulu : entre la recompilation et ici, Android a pu
# relancer l'appli de son cote (la meme relance qu'apres l'installation), auquel cas le processus deja
# en vie tourne encore sur l'ancien code.
$null = Invoke-Adb shell "am force-stop app.toque"
[void](Invoke-Adb shell am start -n app.toque/.ui.MainActivity)
# Android 6's adbd serves a single Wi-Fi client: adbd-veilleur.sh restarts it when a vanished client blocks it.
$out = Invoke-Adb shell "su -c 'cp /data/local/tmp/adbd-veilleur.sh /data/adb/service.d/adbd-veilleur.sh && chmod 755 /data/adb/service.d/adbd-veilleur.sh && echo installed'"
if ($out -notmatch "installed") { Stop-Install ("cannot install adbd-veilleur.sh: " + $out) }
Write-Host ""
Write-Host "Bae is running. On the robot:"
Write-Host "  1. Settings > Machine > Real machine > Apply (first test: EMPTY bowl)."
if ($canSetHome) {
    Write-Host "  2. Settings > Advanced > Startup: 'Open Bae when the robot starts' (do this once Bae works)."
} else {
    # True on a Connect: SyncService brings Bae to the front at boot (Prefs.bootLaunch), and the
    # Startup section cannot read or write the home app on Android 6.
    Write-Host "  2. Toque now opens by itself when the robot starts (the Startup section does not apply to this robot)."
}
if ($stock -eq "com.tecpal.device.mc30") {
    Write-Host "  (Smart) Robot > Entretien > 'Peser le bol vide': TWO weighings, EMPTY bowl in place, first with"
    Write-Host "          the lid OFF, then with the lid on and locked, cap included (Bae chains the second one:"
    Write-Host "          do not stop at the first). Required: the scale weighs the bowl and its lid too. Until"
    Write-Host "          both are done the scale shows '-' and the phone app refuses to heat."
}
Write-Host "  3. Settings > Lidl recipes > Sync."
Write-Host "Android settings stay two taps away: Settings > Android."
Write-Host "To undo everything: tools\restore-robot.ps1"
exit 0
