# Which robot is this, and what belongs to it. Dot-sourced by tools\restore-robot.ps1 and
# tools\install-robot.ps1: ONLY functions here, no param() block and no variable at the top level.
# Dot-sourcing runs in the caller's scope, so anything else would overwrite the caller's own
# variables — $adb in particular, which install-robot.ps1 receives from toque-setup.ps1 with -Adb.

# Same positive recognition as BoardModel.detect (core): a model must be identified positively.
# Returns the stock app package, or $null when the robot is ambiguous — then we refuse, we do not guess.
function Get-StockPackage([string]$productModel, [string]$platform, [string]$hardware) {
    $chips = @($platform, $hardware) | ForEach-Object { $_.Trim().ToLowerInvariant() }
    $smart = ($productModel.Trim().ToLowerInvariant() -eq "spm288") -or ($chips -contains "mt8167")
    $connect = ($chips -contains "mt6580")
    if ($smart -and -not $connect) { return "com.tecpal.device.mc30" }   # Smart SKMS 1200
    if ($connect -and -not $smart) { return "de.silpion.mc2" }           # Connect SKMC 1200
    return $null
}

# Home activity (category.HOME) of the stock app, when it was actually seen on the robot.
# Same values as BoardModel.stockHomeActivity. "" when it is not known: set-home-activity finds the
# home activity of a bare package by itself, and no class name is invented here.
function Get-StockHomeActivity([string]$stockPackage) {
    if ($stockPackage -eq "com.tecpal.device.mc30") { return "com.tecpal.device.activity.MainActivity" }
    return ""
}

# Root shell command run on the robot when Bae is REMOVED for good, after restore.sh succeeded and BEFORE
# `adb uninstall app.toque` (the uid is read from /data/data/app.toque, which the uninstall deletes).
# It takes back what the installation gave Bae in Magisk: bae-root.sh would otherwise give silent root, at
# every boot, to ANY app installed later under the name app.toque, whatever its signature; adbd-veilleur.sh
# would keep restarting adbd. bae-home.sh is not listed: restore.sh removes it once the home is handed back.
# /data/adb/bae-cert (the certificate bae-root.sh compares before giving root) goes too: it only means
# something next to bae-root.sh, removed here, and kept it would refuse root to a Bae signed by another key
# installed later (install-robot.ps1/.sh clear it as well, at every installation).
# Written to sit inside su -c '...' from PowerShell 5.1: no quote of either kind (PowerShell 5.1 does not
# escape double quotes in a native argument), spaces of the SQL escaped with backslashes. Prints "cleaned" only
# when everything went: if Magisk refuses to delete the policy, it prints "magisk-policy-kept" and stops before
# removing anything (Android gives a freed uid to the next app installed, which would inherit a silent root rule).
function Get-UninstallCleanup {
    return 'U=$(stat -c %u /data/data/app.toque 2>/dev/null); [ -z $U ] || magisk --sqlite DELETE\ FROM\ policies\ WHERE\ uid=$U || { echo magisk-policy-kept; exit 3; }; rm -f /data/adb/service.d/bae-root.sh /data/adb/service.d/adbd-veilleur.sh /data/adb/bae-cert && echo cleaned'
}
