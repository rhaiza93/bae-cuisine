# Assistant d'installation de Bae best bae cuisine (Windows, fenêtre en français).
# Il enchaîne les étapes de toque-setup.ps1 et traduit ce que la personne doit faire.
# Lancement : double-clic sur « Installer Bae.cmd ».
# Même dossier que toque-setup.ps1 et AGENTS.md. Une installation commencée dans C:\BaeCuisine (anciennes
# versions de l'assistant) est repérée par toque-setup.ps1, qui dit d'y continuer.
param([string]$Work = "C:\Toque")
$ErrorActionPreference = "Stop"
# Installation commencée avec une ancienne version de l'assistant : on la continue là où elle est.
if (-not $PSBoundParameters.ContainsKey("Work") -and -not (Test-Path (Join-Path $Work "state.json")) -and (Test-Path "C:\BaeCuisine\state.json")) { $Work = "C:\BaeCuisine" }
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
[Windows.Forms.Application]::EnableVisualStyles()

$Setup = Join-Path $PSScriptRoot "toque-setup.ps1"
$StateFile = Join-Path $Work "state.json"
New-Item -ItemType Directory -Force -Path $Work | Out-Null

$Etapes = @(
    @{ Id = "prepare"; Titre = "Téléchargements"; Avant = "L'assistant télécharge les outils nécessaires (environ 150 Mo) et vérifie chacun par son empreinte : adb (Google), Magisk, TWRP, le pilote MediaTek (Microsoft), SP Flash Tool et la dernière version de Bae.`r`n`r`nRien n'est encore fait sur le robot." },
    @{ Id = "driver"; Titre = "Pilote USB"; Avant = "Installation du pilote qui permet au PC de parler au robot éteint.`r`n`r`nWindows va demander une autorisation : cliquez sur Oui." },
    @{ Id = "backup"; Titre = "Sauvegarde du robot"; Avant = "L'assistant copie le démarrage d'origine du robot. C'est votre seul moyen de revenir en arrière : il le vérifie avant d'aller plus loin.`r`n`r`nIl vous faut : le robot éteint, la trappe sous le robot dévissée, le câble USB A-A." },
    @{ Id = "flash-twrp"; Titre = "Outil de réparation"; Avant = "L'assistant écrit TWRP (un outil de réparation) dans le robot, pour pouvoir le rooter.`r`n`r`nNe débranchez rien pendant l'écriture." },
    @{ Id = "root"; Titre = "Préparation du root"; Avant = "Le robot doit afficher TWRP (écran bleu et noir), câble branché. L'assistant prépare le démarrage modifié avec Magisk. Rien n'est écrit pendant cette étape." },
    @{ Id = "flash-root"; Titre = "Root du robot"; Avant = "L'assistant écrit le démarrage modifié dans le robot.`r`n`r`nNe débranchez rien pendant l'écriture." },
    @{ Id = "android"; Titre = "Vérification du root"; Avant = "Le robot a redémarré sur son appli d'origine, câble branché. L'assistant vérifie que le root fonctionne. Gardez un œil sur l'écran du robot : il peut demander une autorisation." },
    @{ Id = "install"; Titre = "Installation de Bae"; Avant = "L'assistant installe Bae best bae cuisine et la règle pour qu'elle s'ouvre au démarrage du robot." },
    @{ Id = "wifi"; Titre = "Wi-Fi (facultatif)"; Avant = "Pour les prochaines mises à jour sans câble. Le robot doit être connecté au Wi-Fi de la maison." }
)

# Traduction des lignes « HUMAN: » du script (repérées par un morceau de phrase).
$Traductions = [ordered]@{
    "memory integrity is ON" = "L'intégrité de la mémoire de Windows bloque le pilote du robot.`r`n`r`n1. Ouvrez Sécurité Windows > Sécurité de l'appareil > Détails de l'isolation du noyau.`r`n2. Désactivez « Intégrité de la mémoire ».`r`n3. Redémarrez le PC, puis relancez « Installer Bae ».`r`n`r`nVous pourrez la réactiver à la fin."
    "PnP Utility" = "Windows demande l'autorisation pour « PnP Utility » : cliquez sur Oui."
    "it can stay plugged into the mains" = "1. Éteignez le robot avec l'interrupteur à l'arrière (il peut rester branché au secteur).`r`n2. Dévissez la trappe de maintenance sous le robot (petit Torx).`r`n3. Branchez le câble USB A-A dans le port de DROITE marqué « Android USB », jamais dans l'autre (il peut griller la carte), et dans un port USB-A du PC."
    "Copy the folder" = "Sauvegarde vérifiée. Copiez le dossier $Work\backup sur une clé USB ou dans le cloud : c'est votre seul retour en arrière."
    "MISSING: MediaTek" = "Le pilote MediaTek n'a pas pu être téléchargé automatiquement. Dans un navigateur, ouvrez le catalogue Microsoft Update (lien dans le journal ci-dessous), téléchargez le fichier indiqué et enregistrez-le dans $Work\downloads, puis réessayez."
    "MISSING: SP Flash Tool" = "SP Flash Tool n'a pas pu être téléchargé automatiquement. Téléchargez SP Flash Tool v5.1924 pour Windows sur spflashtool.com/download (fichier SP_Flash_Tool_v5.1924_Win.rar : une archive RAR, dont le mot de passe est affiché sur cette page) et décompressez-la dans $Work\SP_Flash_Tool, de sorte que flash_tool.exe soit directement dans ce dossier, puis réessayez. L'assistant vérifie ensuite ses fichiers."
    "reached over Wi-Fi only" = "Le PC ne voit le robot que par le Wi-Fi. Branchez le câble USB (appli démarrée), puis réessayez."
    "An installation was already started in" = "Une installation a déjà été commencée dans un autre dossier (sa sauvegarde y est, et le robot est peut-être déjà modifié). Relancez l'assistant avec ce dossier, indiqué dans le journal, ou demandez de l'aide avant d'aller plus loin."
    "Switch the robot ON as soon as the next line appears" = "Robot éteint, câble branché dans le port « Android USB ».`r`n`r`n>>> ALLUMEZ LE ROBOT MAINTENANT avec l'interrupteur arrière. <<<`r`n`r`nL'assistant attend jusqu'à une heure. Ne débranchez rien pendant l'écriture."
    "switch it ON: TWRP" = "Écriture terminée.`r`n`r`n1. Éteignez le robot.`r`n2. DÉBRANCHEZ le câble USB.`r`n3. Rallumez le robot : TWRP s'affiche (écran bleu et noir).`r`n4. Rebranchez le câble.`r`n`r`n(Allumé câble branché, le robot reste bloqué sur un écran de batterie.)"
    "adb does not see TWRP" = "Le PC ne voit pas TWRP. Le robot doit afficher TWRP, et le câble doit être branché APRÈS l'allumage. Débranchez puis rebranchez le câble."
    "switch it ON: the stock" = "Écriture terminée.`r`n`r`n1. Éteignez le robot.`r`n2. DÉBRANCHEZ le câble USB.`r`n3. Rallumez le robot : l'appli Monsieur Cuisine d'origine démarre.`r`n4. Rebranchez le câble."
    "allow USB debugging" = "Sur l'écran du robot : cochez « Toujours autoriser » et appuyez sur OK."
    "adb does not see Android" = "Le PC ne voit pas le robot. L'appli d'origine doit être affichée, et le câble branché après le démarrage. Débranchez puis rebranchez le câble."
    "was refused or missed" = "L'accès superutilisateur de « Shell » a été refusé ou manqué, et Magisk s'en souvient. Magisk vient de s'ouvrir sur le robot : onglet Superutilisateur, trouvez « Shell » et révoquez-le (ou autorisez-le). Puis cliquez sur Continuer."
    "superuser access" = "Sur l'écran du robot, Magisk demande l'accès superutilisateur pour « Shell » : appuyez sur AUTORISER (dans les 10 secondes)."
    "EMPTY bowl" = "Bae est installée.`r`n`r`nDernier réglage, sur le robot : bol VIDE, couvercle fermé, main près de l'interrupteur.`r`nRéglages > Avancé > Machine > Machine réelle > Appliquer. Le badge en haut à droite doit afficher « Prête ».`r`nPuis essayez une cuisson manuelle : 10 s, vitesse 2."
    "Connect the robot with the USB cable" = "Branchez le câble USB au robot (appli démarrée)."
    "not on Wi-Fi" = "Le robot n'est pas sur le Wi-Fi. Dans Bae, touchez 5 fois rapidement l'heure en haut à droite pour ouvrir les réglages Android, connectez le Wi-Fi de la maison, puis revenez avec le bouton « Retour »."
    "Another step is already running" = "Une autre étape tourne déjà dans ce dossier (l'assistant, peut-être fenêtre fermée, ou une autre fenêtre). Attendez qu'elle se termine, puis réessayez : une étape qui attend le robot sous SP Flash Tool abandonne au bout d'une heure au plus. Si plus aucune étape ne peut tourner, terminez le powershell.exe caché dans le Gestionnaire des tâches, ou redémarrez le PC : le verrou disparaît avec lui."
    "ro.adb.secure" = "Ce robot n'exige pas d'autoriser chaque ordinateur sur son écran (ro.adb.secure n'est pas 1) : par le Wi-Fi, n'importe quel appareil de la maison aurait un accès root. L'ADB par le Wi-Fi n'a pas été activé ; gardez le câble pour la maintenance."
    "no longer needed" = "Le câble ne sert plus : revissez la trappe de maintenance. C'est fini, bon appétit !"
    "turn Windows memory integrity back on" = "Vous pouvez réactiver l'intégrité de la mémoire : Sécurité Windows > Sécurité de l'appareil > Isolation du noyau, puis redémarrer."
}
function Traduire([string]$ligne) {
    foreach ($k in $Traductions.Keys) { if ($ligne -like "*$k*") { return $Traductions[$k] } }
    return $ligne
}

function Get-Faites {
    $faites = @{}
    if (Test-Path $StateFile) {
        try {
            $o = Get-Content $StateFile -Raw | ConvertFrom-Json
            foreach ($p in $o.PSObject.Properties) { if ($p.Name -like "done-*") { $faites[$p.Name.Substring(5)] = $true } }
        } catch {}
    }
    return $faites
}

# ------------------------------------------------------------------ fenêtre
$Fond = [Drawing.Color]::FromArgb(20, 23, 28)
$Carte = [Drawing.Color]::FromArgb(30, 34, 41)
$Clair = [Drawing.Color]::FromArgb(236, 238, 241)
$Gris = [Drawing.Color]::FromArgb(150, 156, 166)
$Orange = [Drawing.Color]::FromArgb(242, 140, 40)
$Police = "Segoe UI"

$f = New-Object Windows.Forms.Form
$f.Text = "Installer Bae best bae cuisine"
$f.ClientSize = New-Object Drawing.Size(1000, 660)
$f.MinimumSize = New-Object Drawing.Size(1016, 699)
$f.StartPosition = "CenterScreen"
$f.BackColor = $Fond
$f.ForeColor = $Clair
$f.Font = New-Object Drawing.Font($Police, 10)
$f.AutoScaleMode = "Dpi"

$liste = New-Object Windows.Forms.Panel
$liste.Dock = "Left"
$liste.Width = 260
$liste.BackColor = $Carte
$f.Controls.Add($liste)

$logo = New-Object Windows.Forms.Label
$logo.Text = "Bae"
$logo.Font = New-Object Drawing.Font($Police, 22, [Drawing.FontStyle]::Bold)
$logo.ForeColor = $Orange
$logo.Location = New-Object Drawing.Point(24, 20)
$logo.AutoSize = $true
$liste.Controls.Add($logo)
$sous = New-Object Windows.Forms.Label
$sous.Text = "Installation sur le robot"
$sous.ForeColor = $Gris
$sous.Location = New-Object Drawing.Point(26, 64)
$sous.AutoSize = $true
$liste.Controls.Add($sous)

$lignes = @()
for ($i = 0; $i -lt $Etapes.Count; $i++) {
    $l = New-Object Windows.Forms.Label
    $l.Location = New-Object Drawing.Point(24, (110 + $i * 40))
    $l.Size = New-Object Drawing.Size(230, 30)
    $l.Font = New-Object Drawing.Font($Police, 10.5)
    $liste.Controls.Add($l)
    $lignes += $l
}

$aide = New-Object Windows.Forms.LinkLabel
$aide.Text = "Guide détaillé et aide"
$aide.LinkColor = $Orange
$aide.Location = New-Object Drawing.Point(26, 622)
$aide.AutoSize = $true
$aide.Anchor = "Bottom,Left"
$aide.Add_LinkClicked({ Start-Process "https://github.com/rhaiza93/bae-cuisine/blob/main/docs/INSTALLATION.fr.md" })
$liste.Controls.Add($aide)

# Après l'installation, pour gérer le robot depuis le PC (installer, nettoyer des applis) : ADB Pilot de rerem8433
$pilote = New-Object Windows.Forms.LinkLabel
$pilote.Text = "Gérer le robot ensuite : ADB Pilot"
$pilote.LinkColor = $Gris
$pilote.Location = New-Object Drawing.Point(26, 594)
$pilote.AutoSize = $true
$pilote.Anchor = "Bottom,Left"
$pilote.Add_LinkClicked({ Start-Process "https://github.com/rerem8433/adb_pilot" })
$liste.Controls.Add($pilote)

$titre = New-Object Windows.Forms.Label
$titre.Location = New-Object Drawing.Point(290, 24)
$titre.Size = New-Object Drawing.Size(680, 44)
$titre.Font = New-Object Drawing.Font($Police, 19, [Drawing.FontStyle]::Bold)
$titre.Anchor = "Top,Left,Right"
$f.Controls.Add($titre)

$texte = New-Object Windows.Forms.Label
$texte.Location = New-Object Drawing.Point(292, 76)
$texte.Size = New-Object Drawing.Size(680, 480)
$texte.Font = New-Object Drawing.Font($Police, 11)
$texte.ForeColor = $Clair
$texte.Anchor = "Top,Left,Right"
$f.Controls.Add($texte)

$aFaire = New-Object Windows.Forms.Label
$aFaire.Location = New-Object Drawing.Point(292, 196)
$aFaire.Size = New-Object Drawing.Size(680, 220)
$aFaire.Padding = New-Object Windows.Forms.Padding(16)
$aFaire.Font = New-Object Drawing.Font($Police, 12, [Drawing.FontStyle]::Bold)
$aFaire.BackColor = [Drawing.Color]::FromArgb(58, 40, 18)
$aFaire.ForeColor = [Drawing.Color]::FromArgb(255, 214, 170)
$aFaire.Anchor = "Top,Left,Right"
$aFaire.Visible = $false
$f.Controls.Add($aFaire)

$journal = New-Object Windows.Forms.TextBox
$journal.Multiline = $true
$journal.ReadOnly = $true
$journal.ScrollBars = "Vertical"
$journal.Location = New-Object Drawing.Point(292, 428)
$journal.Size = New-Object Drawing.Size(680, 140)
$journal.Font = New-Object Drawing.Font("Consolas", 8.5)
$journal.BackColor = [Drawing.Color]::FromArgb(12, 14, 17)
$journal.ForeColor = $Gris
$journal.BorderStyle = "None"
$journal.Anchor = "Top,Bottom,Left,Right"
$journal.Visible = $false
$f.Controls.Add($journal)

$bouton = New-Object Windows.Forms.Button
$bouton.Size = New-Object Drawing.Size(250, 46)
$bouton.Location = New-Object Drawing.Point(722, 590)
$bouton.Anchor = "Bottom,Right"
$bouton.FlatStyle = "Flat"
$bouton.FlatAppearance.BorderSize = 0
$bouton.BackColor = $Orange
$bouton.ForeColor = [Drawing.Color]::FromArgb(26, 18, 8)
$bouton.Font = New-Object Drawing.Font($Police, 11.5, [Drawing.FontStyle]::Bold)
$f.Controls.Add($bouton)

$accord = New-Object Windows.Forms.CheckBox
$accord.Text = "J'ai compris : je peux abîmer mon robot, je le fais à mes risques."
$accord.Location = New-Object Drawing.Point(292, 598)
$accord.Size = New-Object Drawing.Size(420, 30)
$accord.Anchor = "Bottom,Left"
$f.Controls.Add($accord)

# ------------------------------------------------------------------ logique
$script:courante = 0
$script:proc = $null
$script:sortie = $null
$script:lu = 0
$script:mode = "accueil"   # accueil, pret, encours, attente, erreur, fini

function Maj-Liste {
    $faites = Get-Faites
    for ($i = 0; $i -lt $Etapes.Count; $i++) {
        $e = $Etapes[$i]
        if ($faites.ContainsKey($e.Id)) { $lignes[$i].Text = [string][char]0x2713 + "  " + $e.Titre; $lignes[$i].ForeColor = [Drawing.Color]::FromArgb(120, 200, 140) }
        elseif ($i -eq $script:courante -and $script:mode -ne "accueil") { $lignes[$i].Text = [string][char]0x25B6 + "  " + $e.Titre; $lignes[$i].ForeColor = $Orange }
        else { $lignes[$i].Text = [string][char]0x25CB + "  " + $e.Titre; $lignes[$i].ForeColor = $Gris }
    }
}

function Prochaine {
    $faites = Get-Faites
    for ($i = 0; $i -lt $Etapes.Count; $i++) { if (-not $faites.ContainsKey($Etapes[$i].Id)) { return $i } }
    return -1
}

function Mode-Etape {
    $texte.Size = New-Object Drawing.Size(680, 110)
    $texte.ForeColor = $Gris
    $accord.Visible = $false
    $journal.Visible = $true
}

function Afficher-Etape {
    $i = Prochaine
    if ($i -lt 0) {
        $script:mode = "fini"
        $titre.Text = "C'est installé !"
        $texte.Text = "Bae best bae cuisine tourne sur le robot. Sur un téléphone connecté au même Wi-Fi, ouvrez l'adresse affichée dans Bae, Réglages > Téléphone, pour le piloter."
        $bouton.Text = "Fermer"
        $bouton.Enabled = $true
        Maj-Liste
        return
    }
    $script:courante = $i
    $script:mode = "pret"
    $e = $Etapes[$i]
    $titre.Text = ("Étape {0} sur {1} : {2}" -f ($i + 1), $Etapes.Count, $e.Titre)
    $texte.Text = $e.Avant
    $aFaire.Visible = $false
    $bouton.Text = "Lancer cette étape"
    $bouton.Enabled = $true
    Maj-Liste
}

function Lancer {
    $e = $Etapes[$script:courante]
    $script:sortie = Join-Path $Work ("assistant-" + $e.Id + ".txt")
    $script:erreurs = Join-Path $Work ("assistant-" + $e.Id + "-erreurs.txt")
    foreach ($x in $script:sortie, $script:erreurs) { if (Test-Path $x) { Remove-Item -Force $x } }
    $script:lu = 0
    $script:mode = "encours"
    $titre.Text = ("Étape {0} sur {1} : {2}" -f ($script:courante + 1), $Etapes.Count, $e.Titre)
    $texte.Text = $e.Avant
    $bouton.Text = "En cours" + [char]0x2026
    $bouton.Enabled = $false
    $aFaire.Visible = $false
    $journal.AppendText("`r`n=== " + $e.Titre + " ===`r`n")
    $argv = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$Setup`"", "-Step", $e.Id, "-Work", "`"$Work`"")
    $script:proc = Start-Process -FilePath powershell.exe -ArgumentList $argv -WindowStyle Hidden -PassThru -RedirectStandardOutput $script:sortie -RedirectStandardError $script:erreurs
    [void]$script:proc.Handle   # garde le handle, sinon ExitCode revient vide
    Maj-Liste
    $minuteur.Start()
}

function Lire-Sortie {
    if (-not $script:sortie -or -not (Test-Path $script:sortie)) { return }
    $neuf = ""
    try {
        $fs = [IO.File]::Open($script:sortie, "Open", "Read", "ReadWrite")
        try {
            [void]$fs.Seek($script:lu, "Begin")
            $sr = New-Object IO.StreamReader($fs, [Text.Encoding]::Default)
            $neuf = $sr.ReadToEnd()
            $script:lu = $fs.Position
        } finally { $fs.Close() }
    } catch { return }
    if (-not $neuf) { return }
    $journal.AppendText(($neuf -replace "`r?`n", "`r`n"))
    foreach ($l in ($neuf -split "`r?`n")) {
        if ($l -like "HUMAN:*") {
            $aFaire.Text = Traduire $l.Substring(6).Trim()
            $aFaire.Visible = $true
        }
    }
}

$minuteur = New-Object Windows.Forms.Timer
$minuteur.Interval = 400
$minuteur.Add_Tick({
    Lire-Sortie
    if ($script:proc -and $script:proc.HasExited) {
        $minuteur.Stop()
        Start-Sleep -Milliseconds 300
        Lire-Sortie
        $code = $script:proc.ExitCode
        $script:proc = $null
        $e = $Etapes[$script:courante]
        if ($null -eq $code) {
            # Code de sortie perdu par Windows : on se fie à l'état enregistré et au journal.
            if ((Get-Faites).ContainsKey($e.Id)) { $code = 0 }
            elseif ($journal.Text -match "Run this step again when it is done\.\s*$") { $code = 3 }
            else { $code = 2 }
        }
        # Sortie d'erreur (PowerShell, outils) : dans le journal quand l'étape a échoué, sinon personne ne la voit.
        if ($code -ne 0 -and $code -ne 3 -and $script:erreurs -and (Test-Path $script:erreurs)) {
            $err = (Get-Content $script:erreurs -Raw -ErrorAction SilentlyContinue)
            if ($err) { $journal.AppendText("Erreurs : " + ($err.Trim() -replace "`r?`n", " ") + "`r`n") }
        }
        if ($code -eq 0) {
            $journal.AppendText("-> étape réussie`r`n")
            $suivante = Prochaine
            if ($aFaire.Visible) {
                # Une consigne reste à suivre avant la suite : on l'affiche et on attend.
                $script:mode = $(if ($suivante -lt 0) { "fini" } else { "attente" })
                $titre.Text = $(if ($suivante -lt 0) { "C'est installé !" } else { "À vous : " + $e.Titre + " réussie" })
                $texte.Text = $(if ($suivante -lt 0) { "Bae best bae cuisine tourne sur le robot." } else { "Faites ce qui est indiqué ci-dessous, puis continuez." })
                $bouton.Text = $(if ($suivante -lt 0) { "Fermer" } else { "C'est fait, continuer" })
                $bouton.Enabled = $true
                Maj-Liste
            } else { Afficher-Etape }
        } elseif ($code -eq 3) {
            $script:mode = "attente"
            $titre.Text = "À vous : " + $e.Titre
            $texte.Text = "L'assistant a besoin d'un geste de votre part. Faites-le, puis réessayez : il reprendra cette étape."
            $aFaire.Visible = $true
            $bouton.Text = "C'est fait, réessayer"
            $bouton.Enabled = $true
        } else {
            $script:mode = "erreur"
            $titre.Text = "Arrêt de sécurité : " + $e.Titre
            $stop = ($journal.Lines | Where-Object { $_ -like "STOP:*" } | Select-Object -Last 1)
            $raison = $(if ($stop) { Traduire $stop.Substring(5).Trim() } else { "code $code" })
            $texte.Text = "L'assistant s'est arrêté par sécurité ($raison).`r`nVous pouvez réessayer. Si l'erreur revient, ouvrez le guide en bas à gauche, avec le journal $Work\setup-log.txt."
            $aFaire.Visible = $false
            $bouton.Text = "Réessayer"
            $bouton.Enabled = $true
        }
    }
})

$bouton.Add_Click({
    switch ($script:mode) {
        "accueil" {
            if (-not $accord.Checked) { [void][Windows.Forms.MessageBox]::Show("Cochez la case pour confirmer que vous avez compris les risques.", "Bae"); return }
            Mode-Etape; Afficher-Etape
        }
        "pret" { Lancer }
        "attente" { if ((Prochaine) -ne $script:courante) { Afficher-Etape } else { Lancer } }
        "erreur" { Lancer }
        "fini" { $f.Close() }
    }
})

$f.Add_FormClosing({
    param($s, $ev)
    if ($script:proc -and -not $script:proc.HasExited) {
        # La fenêtre fermée, l'étape continue en arrière-plan jusqu'à sa fin (couper une écriture en cours abîmerait le
        # robot) ; le verrou de toque-setup.ps1 empêche toute autre étape de démarrer dans ce dossier pendant ce temps.
        $r = [Windows.Forms.MessageBox]::Show("Une étape est en cours. Fermer la fenêtre ne l'arrête pas : elle continue en arrière-plan jusqu'à sa fin, et aucune autre étape ne peut démarrer d'ici là. Si le robot est en train d'être écrit, ne l'éteignez pas et ne débranchez rien.`r`n`r`nFermer quand même la fenêtre ?", "Bae", "YesNo", "Warning")
        if ($r -ne "Yes") { $ev.Cancel = $true }
    }
})

# Accueil
$titre.Text = "Bienvenue"
$deja = (Get-Faites).Count
$texte.Text = $(if ($deja -gt 0) { "Une installation est déjà commencée : l'assistant reprendra là où elle s'est arrêtée.`r`n`r`n" } else { "" }) +
    "Cet assistant installe Bae best bae cuisine sur un Monsieur Cuisine Connect SKMC 1200 (révisions A1, B2, C3, D4 et E5 testées). Comptez 1 à 2 heures. SKMC 1100 : ne le lancez pas, voyez la section « Robots compatibles » du site. Monsieur Cuisine Smart (SKMS 1200) : ne le lancez pas non plus, sa procédure est tout autre et manuelle (docs/INSTALLATION-SMART.fr.md).`r`n`r`n" +
    "Il vous faut :`r`n" +
    "   " + [char]0x2022 + "  ce PC Windows 10 ou 11, connecté à Internet ;`r`n" +
    "   " + [char]0x2022 + "  un câble USB-A mâle / USB-A mâle ;`r`n" +
    "   " + [char]0x2022 + "  un petit tournevis Torx, pour la trappe sous le robot.`r`n`r`n" +
    "À savoir, honnêtement :`r`n" +
    "   " + [char]0x2022 + "  il faut rooter le robot : une erreur peut rendre sa tablette inutilisable ;`r`n" +
    "   " + [char]0x2022 + "  la garantie Lidl peut ne plus s'appliquer ;`r`n" +
    "   " + [char]0x2022 + "  l'assistant sauvegarde le robot d'origine avant toute écriture, et s'arrête au moindre doute.`r`n`r`n" +
    "À chaque étape, il vous dit quoi faire (débrancher, allumer, toucher l'écran). Il ne fait jamais tourner le moteur ni chauffer."
$bouton.Text = "Commencer"
Maj-Liste
$f.Add_Shown({ $f.Activate() })
[void]$f.ShowDialog()
