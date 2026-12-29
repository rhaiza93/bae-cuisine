package app.toque.core

import app.toque.core.machine.JobState
import app.toque.core.machine.LedLogic
import app.toque.core.machine.LedMode
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LedLogicTest {
    private val ready = Snapshot(link = LinkState.READY, hasSample = true, actualTempC = 22)

    private fun mode(s: Snapshot, phase: String = "", done: Long = -1, touch: Long = -1) = LedLogic.mode(s, phase, done, touch)

    @Test fun mostUrgentFirst() {
        assertEquals(LedMode.IDLE, mode(ready))
        assertEquals(LedMode.TOUCH, mode(ready, touch = 100))
        val heating = ready.copy(jobState = JobState.RUNNING.name, jobTempLevel = 5)
        assertEquals(LedMode.HEATING, mode(heating))
        assertEquals(LedMode.HEATING, mode(heating, touch = 100))
        assertEquals(LedMode.RUNNING, mode(ready.copy(jobState = JobState.RUNNING.name)))
        assertEquals(LedMode.PAUSED, mode(ready.copy(jobState = JobState.PAUSED.name)))
        assertEquals(LedMode.YOUR_TURN, mode(ready, phase = "add"))
        assertEquals(LedMode.YOUR_TURN, mode(ready, phase = "hand"))
        assertEquals(LedMode.DONE, mode(ready, phase = "done"))
        assertEquals(LedMode.DONE, mode(ready, done = 1_000))
        assertEquals(LedMode.IDLE, mode(ready, done = LedLogic.DONE_MS))
        // danger : couvercle ouvert sur contenu chaud, puis panne
        assertEquals(LedMode.HOT_LID, mode(heating.copy(lidOpen = true, actualTempC = 90), phase = "add"))
        assertEquals(LedMode.FAULT, mode(heating.copy(faultCode = "X", lidOpen = true, actualTempC = 90)))
    }

    @Test fun newSignals() {
        val run = ready.copy(jobState = JobState.RUNNING.name, totalMs = 60_000, remainingMs = 5_000)
        assertEquals(LedMode.COUNTDOWN, mode(run))
        assertEquals(LedMode.RUNNING, mode(run.copy(remainingMs = 30_000)))
        assertEquals(LedMode.WEIGHING, LedLogic.mode(ready, "add", -1, -1, weighing = true))
        assertEquals(LedMode.REFUSED, LedLogic.mode(ready, "", -1, -1, refusedMs = 100))
        assertEquals(LedMode.PHONE, LedLogic.mode(ready, "", -1, -1, phoneMs = 100))
        // une panne passe avant tout
        assertEquals(LedMode.FAULT, LedLogic.mode(ready.copy(faultCode = "X"), "add", -1, -1, 100, 100, true))
        assertEquals(255, LedLogic.weigh(1.0, 0).g)
        assertEquals(0, LedLogic.weigh(1.2, 0).g)
        assertEquals(0, LedLogic.weigh(0.0, 0).r)
        assertEquals(0, LedLogic.color(LedMode.IDLE, 80, 0, 0.0, hot = true).g)
    }

    @Test fun colorsStayInRange() {
        for (m in LedMode.values()) for (t in 0L..5_000L step 37) for (c in listOf(0, 22, 60, 130, 400)) {
            val k = LedLogic.color(m, c, t, 0.0, hot = c >= 60)
            assertTrue("$m $k", k.r in 0..255 && k.g in 0..255 && k.b in 0..255)
        }
        assertEquals(255, LedLogic.heat(130).r)
        assertEquals(0, LedLogic.heat(130).g)
        assertEquals(255, LedLogic.heat(20).b)
    }

    @Test fun ringGoesDarkWithTheScreenWhenNothingIsHappening() {
        for (m in listOf(LedMode.IDLE, LedMode.TOUCH, LedMode.DONE, LedMode.ATTENTION))
            assertEquals("$m écran éteint", LedMode.OFF, LedLogic.asleep(m, screenOn = false, measuredHot = false))
        // écran allumé : rien ne change
        assertEquals(LedMode.IDLE, LedLogic.asleep(LedMode.IDLE, screenOn = true, measuredHot = false))
    }

    @Test fun aSleepingScreenNeverHidesWhatMatters() {
        // ce qui demande de l'attention ou signale un danger reste visible, écran éteint ou non
        for (m in listOf(LedMode.FAULT, LedMode.HOT_LID, LedMode.REFUSED, LedMode.WEIGHING, LedMode.COUNTDOWN,
                LedMode.PHONE, LedMode.YOUR_TURN, LedMode.PAUSED, LedMode.HEATING, LedMode.RUNNING))
            assertEquals("$m écran éteint", m, LedLogic.asleep(m, screenOn = false, measuredHot = false))
        // au repos sur un bol dont la chaleur est mesurée, le rouge « ne touche pas le fond » reste allumé
        assertEquals(LedMode.IDLE, LedLogic.asleep(LedMode.IDLE, screenOn = false, measuredHot = true))
    }

    @Test fun aPresumedHotBowlDoesNotKeepTheRingLitWhileTheScreenSleeps() {
        // Smart : la présomption reste armée au repos ; elle ne doit pas empêcher l'anneau de s'éteindre
        // (constaté le 29/12). L'écran rallumé, le mode d'origine revient tel quel.
        assertEquals(LedMode.OFF, LedLogic.asleep(LedMode.IDLE, screenOn = false, measuredHot = false))
        assertEquals(LedMode.IDLE, LedLogic.asleep(LedMode.IDLE, screenOn = true, measuredHot = false))
    }

    @Test fun everyChannelIsReallyWrittenEvenZero() {
        // « echo 0>f » n'écrit rien (redirection du descripteur 0) : l'espace avant « > » est obligatoire
        val line = LedLogic.shellLine(app.toque.core.machine.Rgb(0, 7, 255), "/sys/class/leds")
        assertEquals("echo 0 > /sys/class/leds/red/brightness; echo 7 > /sys/class/leds/green/brightness; echo 255 > /sys/class/leds/blue/brightness\n", line)
        assertTrue(!Regex("""\d>""").containsMatchIn(line))
    }

    @Test fun theDefaultIdleLightIsTheEmberOfBefore() {
        // sans thème choisi, rien ne change : la braise orange à 35 %
        assertEquals(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false),
            LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = app.toque.core.machine.RingTheme.DEFAULT))
        assertEquals(app.toque.core.machine.Rgb(89, 25, 0), LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false))
    }

    @Test fun theChosenIdleColourAndLevelOnlyChangeTheRestingLight() {
        val violet = app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.VIOLET, 100)
        assertEquals(app.toque.core.machine.IdleColor.VIOLET.rgb, LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = violet))
        val dim = app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.VIOLET, 10)
        assertTrue(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = dim).b < 40)
        // les couleurs qui ont un sens ne bougent pas, quel que soit le thème
        for (m in LedMode.values().filter { it != LedMode.IDLE })
            assertEquals("$m", LedLogic.color(m, 90, 1234, 0.5, hot = true), LedLogic.color(m, 90, 1234, 0.5, hot = true, theme = violet))
        // bol chaud au repos : le rouge « ne touche pas le fond », pas la couleur choisie
        assertEquals(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = true), LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = true, theme = violet))
    }

    @Test fun rainbowTurnsSlowlyAndOffIsDark() {
        val rainbow = app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.RAINBOW, 100)
        val a = LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = rainbow)
        val b = LedLogic.color(LedMode.IDLE, 20, app.toque.core.machine.RingTheme.RAINBOW_MS / 3, 0.0, hot = false, theme = rainbow)
        assertTrue(a != b)
        assertTrue(!LedLogic.stillIdle(rainbow))
        assertTrue(LedLogic.stillIdle(app.toque.core.machine.RingTheme.DEFAULT))
        val off = app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.OFF, 100)
        assertEquals(app.toque.core.machine.Rgb(0, 0, 0), LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = off))
    }

    @Test fun aStoredThemeIsReadBackAndAnUnknownOneFallsBackToTheDefault() {
        assertEquals(app.toque.core.machine.IdleColor.MINT, app.toque.core.machine.IdleColor.of("MINT"))
        assertEquals(app.toque.core.machine.IdleColor.EMBER, app.toque.core.machine.IdleColor.of("n'importe quoi"))
        assertEquals(app.toque.core.machine.IdleColor.EMBER, app.toque.core.machine.IdleColor.of(null))
        assertEquals(10, app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.MINT, -5).level)
        assertEquals(100, app.toque.core.machine.RingTheme(app.toque.core.machine.IdleColor.MINT, 500).level)
    }

    // ---- anneau du Smart : rouge, vert très fort, blanc à la place du bleu (vu sur le robot le 29/12) ----

    private val rgw = app.toque.core.machine.RingLeds.RGW
    private fun rgb(r: Int, g: Int, b: Int) = app.toque.core.machine.Rgb(r, g, b)
    private fun theme(c: app.toque.core.machine.IdleColor, level: Int = 100) = app.toque.core.machine.RingTheme(c, level)

    @Test fun onTheSmartTheIdleColoursAreTheValuesSeenRightOnTheRobot() {
        val seen = mapOf(
            app.toque.core.machine.IdleColor.EMBER to rgb(255, 2, 0),   // orange foncé
            app.toque.core.machine.IdleColor.SUN to rgb(255, 30, 0),    // jaune
            app.toque.core.machine.IdleColor.PINK to rgb(255, 0, 25),   // rose léger
            app.toque.core.machine.IdleColor.GREEN to rgb(0, 255, 0),
            app.toque.core.machine.IdleColor.MINT to rgb(0, 255, 60),   // blanc-vert
            app.toque.core.machine.IdleColor.WHITE to rgb(255, 12, 50)) // blanc
        for ((c, v) in seen) assertEquals("$c", v, LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = theme(c), leds = rgw))
    }

    @Test fun onTheSmartOnlyShowableColoursAreOfferedAndAnImpossibleOneFallsBackToEmber() {
        val p = app.toque.core.machine.IdleColor.palette(rgw)
        assertTrue(p.none { it.rgw == null })
        assertTrue(app.toque.core.machine.IdleColor.NIGHT_BLUE !in p && app.toque.core.machine.IdleColor.VIOLET !in p)
        assertEquals(8, p.size)
        assertEquals(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = theme(app.toque.core.machine.IdleColor.EMBER), leds = rgw),
            LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = theme(app.toque.core.machine.IdleColor.VIOLET), leds = rgw))
        // le Connect garde sa palette et ses couleurs
        assertEquals(listOf("EMBER", "NIGHT_BLUE", "MINT", "VIOLET", "PINK", "WARM_WHITE", "RAINBOW", "OFF"),
            app.toque.core.machine.IdleColor.palette(app.toque.core.machine.RingLeds.RGB).map { it.name })
        assertEquals(app.toque.core.machine.RingLeds.RGW, app.toque.core.machine.RingLeds.of(app.toque.core.machine.BoardModel.SMART))
        assertEquals(app.toque.core.machine.RingLeds.RGB, app.toque.core.machine.RingLeds.of(app.toque.core.machine.BoardModel.CONNECT))
        assertEquals(app.toque.core.machine.RingLeds.RGB, app.toque.core.machine.RingLeds.of(null))
    }

    @Test fun theRingTypeCanBeForcedWhenTheBoardGuessIsWrong() {
        val auto = app.toque.core.machine.RingLedsChoice.AUTO
        val rgbChoice = app.toque.core.machine.RingLedsChoice.RGB
        val rgwChoice = app.toque.core.machine.RingLedsChoice.RGW
        // par défaut on suit la carte, comme avant
        assertEquals(app.toque.core.machine.RingLeds.RGB, auto.resolve(app.toque.core.machine.BoardModel.CONNECT))
        assertEquals(app.toque.core.machine.RingLeds.RGW, auto.resolve(app.toque.core.machine.BoardModel.SMART))
        assertEquals(app.toque.core.machine.RingLeds.RGB, auto.resolve(null))
        // l'issue #39 : un Connect dont l'anneau est en réalité RGW, forcé à la main
        assertEquals(app.toque.core.machine.RingLeds.RGW, rgwChoice.resolve(app.toque.core.machine.BoardModel.CONNECT))
        assertEquals(app.toque.core.machine.RingLeds.RGW, rgwChoice.resolve(null))
        // et l'inverse : un Smart dont l'anneau serait RGB
        assertEquals(app.toque.core.machine.RingLeds.RGB, rgbChoice.resolve(app.toque.core.machine.BoardModel.SMART))
        // lecture du réglage : inconnu ou absent → automatique
        assertEquals(auto, app.toque.core.machine.RingLedsChoice.of(null))
        assertEquals(auto, app.toque.core.machine.RingLedsChoice.of("n'importe quoi"))
        assertEquals(rgwChoice, app.toque.core.machine.RingLedsChoice.of("RGW"))
        assertEquals(rgbChoice, app.toque.core.machine.RingLedsChoice.of("RGB"))
    }

    @Test fun aLowIntensityKeepsTheHueOnTheSmart() {
        // braise à 10 % : le vert 2 ne doit pas tomber à 0 (sinon rouge pur)
        val c = LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = theme(app.toque.core.machine.IdleColor.EMBER, 10), leds = rgw)
        assertEquals(rgb(26, 1, 0), c)
    }

    @Test fun wantedColoursAreConvertedForTheSmartRingAsMeasured() {
        assertEquals(rgb(255, 0, 0), LedLogic.toRgw(rgb(255, 0, 0)))
        assertEquals(rgb(255, 31, 0), LedLogic.toRgw(rgb(255, 255, 0)))   // jaune : vert 30 vu jaune
        assertEquals(rgb(255, 6, 0), LedLogic.toRgw(rgb(255, 120, 0)))    // orange : vert 4 à 7 vu orange
        assertEquals(rgb(0, 255, 0), LedLogic.toRgw(rgb(0, 255, 0)))
        assertEquals(rgb(0, 0, 255), LedLogic.toRgw(rgb(0, 0, 255)))      // le bleu devient le blanc
        assertEquals(rgb(255, 12, 51), LedLogic.toRgw(rgb(255, 255, 255))) // blanc : 255,12,50 vu blanc
        assertEquals(rgb(255, 0, 25), LedLogic.toRgw(rgb(255, 0, 255)))   // magenta : rose léger, vu sur le robot
        assertEquals(rgb(0, 0, 0), LedLogic.toRgw(rgb(0, 0, 0)))
        // « à toi » (ambre) ne sort plus vert : le vert reste sous le seuil du jaune
        val yourTurn = LedLogic.color(LedMode.YOUR_TURN, 20, 250, 0.0, hot = false, leds = rgw)
        assertTrue("$yourTurn", yourTurn.g in 1..31 && yourTurn.r > 5 * yourTurn.g)
        // bol chaud au repos : le même rouge sur les deux anneaux
        assertEquals(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = true),
            LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = true, theme = theme(app.toque.core.machine.IdleColor.MINT), leds = rgw))
        // l'arc-en-ciel tourne aussi sur le Smart
        val rb = theme(app.toque.core.machine.IdleColor.RAINBOW)
        assertTrue(LedLogic.color(LedMode.IDLE, 20, 0, 0.0, hot = false, theme = rb, leds = rgw) !=
            LedLogic.color(LedMode.IDLE, 20, app.toque.core.machine.RingTheme.RAINBOW_MS / 3, 0.0, hot = false, theme = rb, leds = rgw))
    }
}
