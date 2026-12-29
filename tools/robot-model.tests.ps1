# Tests of tools\robot-model.ps1 and of the contracts that depend on it. They need neither a robot,
# nor adb, nor the network: every check reads a function or a script file.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\robot-model.tests.ps1
$ErrorActionPreference = "Stop"
$Tools = $PSScriptRoot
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

function Text([string]$relative) { return (Get-Content (Join-Path $Tools $relative) -Raw) }

. (Join-Path $Tools "robot-model.ps1")

# --------------------------------------------------------------- which robot is this
Check "a Connect gets its own stock app" {
    (Get-StockPackage "SPM188A" "mt6580" "mt6580") -eq "de.silpion.mc2"
}
Check "a Smart gets its own stock app, never the Connect's" {
    (Get-StockPackage "SPM288" "mt8167" "mt8167") -eq "com.tecpal.device.mc30"
}
Check "a Smart recognised by its model alone is still a Smart" {
    (Get-StockPackage "SPM288" "" "") -eq "com.tecpal.device.mc30"
}
Check "a Connect recognised by its chip alone is still a Connect" {
    (Get-StockPackage "" "mt6580" "") -eq "de.silpion.mc2"
}
Check "a robot that says nothing is refused, not guessed" {
    $null -eq (Get-StockPackage "" "" "")
}
Check "a robot that answers both chips at once is refused" {
    # Re-enabling the wrong stock app leaves it unable to cook: ambiguity must never resolve itself.
    ($null -eq (Get-StockPackage "SPM288" "mt6580" "mt6580")) -and
        ($null -eq (Get-StockPackage "" "mt8167" "mt6580"))
}
Check "a third robot (neither Connect nor Smart) is refused, with no default package" {
    ($null -eq (Get-StockPackage "SPM999" "mt6735" "mt6735")) -and
        ($null -eq (Get-StockPackage "SKMC 1100" "mt6572" "mt6572"))
}
Check "the robot's own spelling of its answers does not change the verdict" {
    ((Get-StockPackage " spm288 " " MT8167 " "") -eq "com.tecpal.device.mc30") -and
        ((Get-StockPackage "" " MT6580 " "") -eq "de.silpion.mc2")
}
Check "the Smart's stock home activity is the one seen on the robot, the Connect's is not invented" {
    ((Get-StockHomeActivity "com.tecpal.device.mc30") -eq "com.tecpal.device.activity.MainActivity") -and
        ((Get-StockHomeActivity "de.silpion.mc2") -eq "") -and ((Get-StockHomeActivity "") -eq "")
}
Check "dot-sourcing robot-model.ps1 leaves the caller's own adb alone (it is passed with -Adb)" {
    # Dot-sourcing runs in the caller's scope: a param() block or a top-level $adb in the helper
    # would silently replace the adb that toque-setup.ps1 hands to install-robot.ps1.
    $attendu = "C:\outil\a-moi\adb.exe"
    $adb = $attendu
    . (Join-Path $Tools "robot-model.ps1")
    ($adb -eq $attendu) -and ((Get-StockPackage "SPM288" "" "") -eq "com.tecpal.device.mc30")
}

# --------------------------------------------------------------- what the scripts do with it
Check "restore.sh refuses to run without a package, and hardcodes none" {
    $sh = Text "robot\restore.sh"
    ($sh -match 'P="\$1"') -and ($sh -match 'if \[ -z "\$P" \]') -and ($sh -notmatch '(?m)^P=[a-z]')
}
Check "restore.sh takes the stock home activity as its second argument" {
    (Text "robot\restore.sh") -match 'H="\$2"'
}
Check "restore.sh judges the package by the OUTPUT of pm path, not by its exit code" {
    # Some Android builds exit 0 for a package that is not installed; a false "installed" here would
    # re-enable nothing and still announce success.
    $sh = Text "robot\restore.sh"
    ($sh -match '-z "\$\(pm path "\$P"') -and ($sh -match '(?m)^\s*exit 2')
}
Check "restore-robot.ps1 refuses a robot it cannot name, before it writes anything to it" {
    $ps = Text "restore-robot.ps1"
    $stop = $ps.IndexOf("Nothing was changed")
    $push = $ps.IndexOf("Invoke-Adb push")
    ($ps -match "Get-StockPackage") -and $stop -gt 0 -and $push -gt 0 -and $stop -lt $push
}
Check "restore-robot.ps1 can be dot-sourced for tests without talking to a robot" {
    (Text "restore-robot.ps1") -match '\$MyInvocation\.InvocationName -eq "\."'
}
Check "install-robot.ps1 takes the model functions from the shared helper, not from restore-robot.ps1" {
    $ps = Text "install-robot.ps1"
    ($ps -match 'robot-model\.ps1') -and ($ps -notmatch '\.\s*\(Join-Path[^\r\n]*restore-robot\.ps1')
}
Check "install-robot.ps1 hands set-home.sh the package the robot named, never a hardcoded one" {
    $ps = Text "install-robot.ps1"
    ($ps -match "Get-StockHomeActivity") -and ($ps -notmatch "de\.silpion\.mc2'") -and
        ($ps -match 'bae-set-home\.sh \$arg')
}
Check "install-robot.ps1 says so instead of choosing, when the robot is neither a Connect nor a Smart" {
    (Text "install-robot.ps1") -match "neither recognised as a Connect nor as a Smart"
}

# --------------------------------------------------------------- the published installer zip
# install-robot.ps1 and restore-robot.ps1 dot-source robot-model.ps1 from their own folder; if
# release.yml does not zip it, the installer crashes on the last step (issue #38, v1.8.0).
Check "the installer zip (release.yml) bundles every .ps1 that install-robot/restore-robot dot-source" {
    $yml = Get-Content (Join-Path (Split-Path $Tools) ".github/workflows/release.yml") -Raw
    $zipLine = [regex]::Match($yml, '(?m)^\s*zip -r BaeCuisine-Installeur\.zip (.+)$').Groups[1].Value
    if (-not $zipLine) { throw "zip line not found in release.yml" }
    $missing = @()
    foreach ($s in "install-robot.ps1", "restore-robot.ps1") {
        foreach ($m in [regex]::Matches((Text $s), 'Join-Path \$PSScriptRoot "([^"]+\.ps1)"')) {
            $dep = "tools/" + $m.Groups[1].Value
            if ($zipLine -notmatch [regex]::Escape($dep)) { $missing += "$s -> $dep" }
        }
    }
    if ($missing.Count) { throw ("not in the installer zip: " + ($missing -join ", ")) }
    $true
}

Write-Host ""
Write-Host ("{0} tests, {1} failed" -f $script:count, $script:failures)
if ($script:failures -gt 0) { exit 1 }
