package app.toque.core

import app.toque.core.machine.Accessory
import app.toque.core.machine.BoardOffer
import app.toque.core.machine.JobKind
import app.toque.core.machine.Programs
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Setting
import app.toque.core.machine.Snapshot
import app.toque.core.machine.Verdict
import app.toque.core.machine.Violation
import app.toque.core.protocol.ConnectCodec
import app.toque.core.protocol.Direction
import app.toque.core.protocol.Mcc
import app.toque.core.protocol.Operation
import app.toque.core.protocol.SmartCodec
import app.toque.core.protocol.SmartProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ce que l'interface a le droit de proposer selon la base. Ces règles remplacent les suppositions
 * « Connect » codées en dur dans les écrans : un écran ne doit jamais comparer un nom de modèle.
 */
class BoardOfferTest {

    // ------------------------------------------------------------------ température affichée

    /** Le Connect écrit toujours sa mesure : « < 37° » y veut bien dire « pas encore chaud ». */
    @Test fun theConnectAlwaysShowsItsReading() {
        assertNull(BoardOffer.unreadableTemp(ConnectCodec, Snapshot(hasSample = true, actualTempC = 0)))
        assertNull(BoardOffer.unreadableTemp(ConnectCodec, Snapshot(hasSample = true, actualTempC = 72)))
    }

    /**
     * Le Smart renvoie 0 °C à l'arrêt, bol bouillant compris : ce zéro ne s'écrit jamais. On écrit ce
     * qu'on sait à la place, « chaud ? » tant que le contrôleur présume le contenu chaud.
     */
    @Test fun aZeroFromTheSmartIsNeverWrittenAsCold() {
        val atRest = Snapshot(hasSample = true, actualTempC = 0, tempReliable = false)
        assertEquals("chaud ?", BoardOffer.unreadableTemp(SmartCodec(), atRest.copy(contentMayBeHot = true)))
        assertEquals("inconnue", BoardOffer.unreadableTemp(SmartCodec(), atRest))
        // une valeur au-dessus de zéro, elle, se montre (pendant et après une chauffe)
        assertNull(BoardOffer.unreadableTemp(SmartCodec(), atRest.copy(actualTempC = 70, contentMayBeHot = true)))
    }

    /** Les confirmations de mixage chaud citent le motif de la sécurité, qui sait si la mesure vaut. */
    @Test fun aRefusalGivesTheReasonOfItsCode() {
        val v = Verdict.refuse(listOf(Violation("speed", "vitesse"), Violation(SafetyPolicy.HOT_BLEND, "le bol a chauffé")))
        assertEquals("le bol a chauffé", v.reason(SafetyPolicy.HOT_BLEND))
        assertNull(v.reason("absent"))
    }

    // ------------------------------------------------------------------ Connect : rien ne change

    @Test
    fun connectOffreTousLesProgrammes() {
        assertTrue(BoardOffer.offers(Programs.manual(2, 0, Direction.CLOCKWISE, 60_000L), ConnectCodec))
        assertTrue(BoardOffer.offers(Programs.knead(), ConnectCodec))
        assertTrue(BoardOffer.offers(Programs.steam(), ConnectCodec))
        assertTrue(BoardOffer.offers(Programs.toast(), ConnectCodec))
        assertTrue(BoardOffer.offersTurbo(ConnectCodec))
    }

    /**
     * Ce que le sélecteur de l'écran manuel propose sur le Connect : les degrés de **sa** table, zéro
     * compris, tous acceptés par sa base. (`ManualScreen.tempSteps` lit `BoardCodec.boardTemperaturesC`.)
     */
    @Test
    fun connectOffreToutesLesTemperaturesDeLaTable() {
        val degres = ConnectCodec.boardTemperaturesC
        assertEquals(Mcc.TEMPERATURE_LEVELS.size, degres.size)
        assertEquals(0, degres.first())
        assertEquals(130, degres.last())
        // Le sélecteur ne doit proposer que des degrés que la base sait désigner.
        for (c in degres) assertTrue("degré $c", c == 0 || ConnectCodec.levelForCelsius(c) > 0)
    }

    // ------------------------------------------------------------------ Smart

    @Test
    fun smartOffreManuelPetrirEtTurbo() {
        val smart = SmartCodec()
        assertTrue(BoardOffer.offers(Programs.manual(2, 0, Direction.CLOCKWISE, 60_000L), smart))
        assertTrue(BoardOffer.offers(Programs.knead(), smart))
        assertTrue(BoardOffer.offersTurbo(smart))
    }

    /**
     * Rissoler est de nouveau proposé sur le Smart : sa phase chauffée à l'arrêt passe par
     * `SAISIR_REPOS`, et c'est `BoardOffer.forBoard` qui l'y pose.
     *
     * Vapeur reste refusé, et le refus doit rester **motivé** — pas une exception. La Vapeur de Bae
     * tourne à vitesse 0, réglage libre que la base n'admet pas, et la table de la base n'a aucun
     * programme de vapeur : il n'existe aucune voie mesurée pour elle.
     */
    @Test
    fun smartOffreRissolerMaisPasVapeur() {
        val smart = SmartCodec()
        assertTrue(BoardOffer.offers(Programs.toast(), smart))
        assertEquals(
            SmartProgram.SAISIR_REPOS,
            BoardOffer.forBoard(Programs.toast(), smart).phases.last().setting.program,
        )
        assertFalse(BoardOffer.offers(Programs.steam(), smart))
        val refus = BoardOffer.boardRefusal(Programs.steam(), smart)
        assertNotNull(refus)
        assertTrue(refus!!.code in BoardOffer.BOARD_CODES)
        assertTrue("motif lisible : ${refus.message}", refus.message.isNotEmpty())
    }

    /**
     * `forBoard` ne pose un programme que là où la base refuse le réglage libre, et seulement celui
     * qui décrit la phase **exactement** : la phase active de Rissoler reste en réglage libre, la
     * phase chauffée à l'arrêt prend `SAISIR_REPOS` et non `SAISIR_BRASSE`, qui la précède dans la
     * table mais tourne à vitesse 1.
     */
    @Test
    fun forBoardNePoseUnProgrammeQueLaOuLaBaseRefuseLeReglageLibre() {
        val smart = SmartCodec()
        val phases = BoardOffer.forBoard(Programs.toast(), smart).phases
        assertEquals(null, phases.first().setting.program)
        assertEquals(SmartProgram.SAISIR_REPOS, phases.last().setting.program)
        // Pétrir n'a besoin de rien : la base accepte ses deux réglages tels quels.
        assertTrue(BoardOffer.forBoard(Programs.knead(), smart).phases.all { it.setting.program == null })
        // Et le Connect ne reçoit jamais de programme : il le refuserait.
        assertEquals(Programs.toast(), BoardOffer.forBoard(Programs.toast(), ConnectCodec))
        // Un réglage isolé suit la même traduction, sans quoi un bouton serait masqué à tort.
        assertTrue(BoardOffer.offersSetting(phases.last().setting.copy(program = null), JobKind.TOAST, smart))
        // Un programme déjà désigné n'est jamais remplacé par un autre : c'est la base qui le juge.
        val impose = Programs.toast().phases.last().setting.copy(program = SmartProgram.SAISIR_BRASSE)
        assertEquals(SmartProgram.SAISIR_BRASSE, BoardOffer.forBoard(impose, smart).program)
    }

    /**
     * Pont entre les deux tables de température : un degré de la table de l'application se demande par
     * son cran seul ; les 40 °C du Smart, absents de cette table, joignent le cran du fil au cran de
     * l'application le plus proche en dessous.
     */
    @Test
    fun withTemperatureFaitLePontEntreLesDeuxTables() {
        val smart = SmartCodec()
        val nu = Setting(Operation.STANDARD, 1, 0, Direction.CLOCKWISE)
        val quatreVingtDix = BoardOffer.withTemperature(nu, 90, smart)!!
        assertEquals(Mcc.levelForCelsius(90), quatreVingtDix.temperatureLevel)
        assertEquals(null, quatreVingtDix.smartTemperatureLevel)
        val quarante = BoardOffer.withTemperature(nu, 40, smart)!!
        assertEquals(1, quarante.temperatureLevel)
        assertEquals(2, quarante.smartTemperatureLevel)
        assertTrue("la base accepte ce réglage", BoardOffer.offersSetting(quarante, JobKind.MANUAL, smart))
        // Le Connect ne sait pas tenir 40 °C, et on ne lui en fabrique pas un cran approché.
        assertEquals(null, BoardOffer.withTemperature(nu, 40, ConnectCodec))
        // Un degré hors des deux tables n'est tenu par personne.
        assertEquals(null, BoardOffer.withTemperature(nu, 41, smart))
        // Un cran du fil déjà posé s'efface quand la température redevient dicible par l'application.
        assertEquals(null, BoardOffer.withTemperature(quarante, 90, smart)!!.smartTemperatureLevel)
    }

    /** Un refus qui ne vient pas de la base (contenu chaud, durée) ne masque jamais un bouton. */
    @Test
    fun seulsLesRefusDeLaBaseMasquent() {
        // durée trop longue : refus de sécurité, pas de la base
        val trop = Programs.manual(8, 0, Direction.CLOCKWISE, 60 * 60_000L)
        assertNull(BoardOffer.boardRefusal(trop, ConnectCodec))
        assertTrue(BoardOffer.offers(trop, ConnectCodec))
    }

    @Test
    fun smartRefuseUnReglageHorsDeSaGrammaire() {
        val smart = SmartCodec()
        // Malaxer n'existe qu'à vitesse 4 sans chauffe sur le Smart.
        assertFalse(BoardOffer.offersSetting(Setting(Operation.KNEAD, 2, 0, Direction.CLOCKWISE), JobKind.KNEAD, smart))
    }

    // ------------------------------------------------------------------ température non fiable

    /** Une base sans Turbo ne doit pas voir le bouton, ni laisser passer une étape Turbo. */
    @Test
    fun uneBaseSansTurboNOffrePasLeTurbo() {
        val sansTurbo = FakeCodec(refused = setOf(Operation.TURBO))
        assertFalse(BoardOffer.offersTurbo(sansTurbo))
        assertTrue(BoardOffer.offersTurbo(FakeCodec()))
        val etape = app.toque.core.recipes.StepMachine(app.toque.core.recipes.StepProgram.TURBO, 0)
        assertTrue(etape.violations(FakeCodec()).isEmpty())
        assertTrue(etape.violations(sansTurbo).isNotEmpty())
    }

    @Test
    fun zeroDegreNeSeLitPasCommeFroidQuandLaMesureEstNonFiable() {
        val smart = SmartCodec()
        assertFalse(smart.temperatureReliable)
        assertFalse(BoardOffer.coldIsReadable(smart, 0))
        // une mesure positive reste vraie sur les deux bases
        assertTrue(BoardOffer.coldIsReadable(smart, 45))
        // sur le Connect, 0 °C veut bien dire « sous le seuil de la sonde »
        assertTrue(BoardOffer.coldIsReadable(ConnectCodec, 0))
        assertFalse(BoardOffer.coldIsReadable(FakeCodec(reliable = false), 0))
    }

    /**
     * La même règle vue depuis l'instantané (`Snapshot.tempReadable`), celle que consultent les surfaces
     * sans codec sous la main : la jauge du téléphone et le relevé « mixage chaud » du journal de bord.
     */
    @Test
    fun unZeroNonMesureNeSEcritPasEnDegres() {
        val smart = app.toque.core.machine.Snapshot(hasSample = true, tempReliable = false, actualTempC = 0)
        assertFalse(smart.tempReadable)
        // une lecture positive s'écrit, même sur cette base : elle sous-estime, elle ne surestime pas
        assertTrue(smart.copy(actualTempC = 45).tempReadable)
        // le Connect mesure : son 0 °C est une mesure et s'écrit
        assertTrue(app.toque.core.machine.Snapshot(hasSample = true, actualTempC = 0).tempReadable)
        // pas d'échantillon : rien à écrire, quelle que soit la base
        assertFalse(app.toque.core.machine.Snapshot(hasSample = false, actualTempC = 90).tempReadable)
    }

    // ------------------------------------------------------------------ bornes de la base

    /**
     * Un réglage hors des bornes de la base n'est jamais « proposable ».
     * `SafetyPolicy.checkSetting` rend la main sur `speed_range` / `temp_range` **avant** de croiser
     * la base : sans ces deux codes, `offers` répondait « oui » par vacuité.
     */
    @Test
    fun unReglageHorsDesBornesDeLaBaseNEstPasProposable() {
        val lente = FakeCodec(speedMax = 4)
        assertTrue(BoardOffer.offers(Programs.manual(4, 0, Direction.CLOCKWISE, 60_000L), lente))
        assertFalse(BoardOffer.offers(Programs.manual(8, 0, Direction.CLOCKWISE, 60_000L), lente))
        assertFalse(BoardOffer.offersSetting(Setting(Operation.STANDARD, 8, 0, Direction.CLOCKWISE), JobKind.MANUAL, lente))

        val courte = FakeCodec(levels = 5)
        assertTrue(BoardOffer.offers(Programs.manual(1, 4, Direction.CLOCKWISE, 60_000L), courte))
        assertFalse(BoardOffer.offers(Programs.manual(1, 10, Direction.CLOCKWISE, 60_000L), courte))
    }

    /**
     * Une base qui refuserait l'arrêt ne doit pas être dite « proposable » non plus : la sécurité ne
     * croise pas une phase de repos avec la base (`Setting.isRest` rend la main aussitôt).
     */
    @Test
    fun uneBaseQuiRefuseLArretNEstPasProposable() {
        val sansStop = FakeCodec(refused = setOf(Operation.STOP))
        // Pétrir contient une phase de repos entre ses deux sens.
        assertTrue(Programs.knead().phases.any { it.setting.isRest })
        assertTrue(BoardOffer.offers(Programs.knead(), FakeCodec()))
        assertFalse(BoardOffer.offers(Programs.knead(), sansStop))
        assertFalse(BoardOffer.offersSetting(Setting.STOP, JobKind.MANUAL, sansStop))
        assertTrue(BoardOffer.offersSetting(Setting.STOP, JobKind.MANUAL, FakeCodec()))
    }

    // ------------------------------------------------------------------ motif affiché

    /**
     * Fouet + Turbo : l'écran ne montre que le premier motif, il doit nommer le vrai problème
     * (« Pas de Turbo avec le fouet »), pas la limite de vitesse du fouet, qui n'en découle.
     */
    @Test
    fun leFouetEtLeTurboNommentLeVraiProbleme() {
        val etape = app.toque.core.recipes.StepMachine(
            app.toque.core.recipes.StepProgram.TURBO, 0, accessory = Accessory.WHISK,
        )
        val v = etape.violations(ConnectCodec)
        assertTrue(v.isNotEmpty())
        assertEquals("accessory_turbo", v.first().code)
        assertEquals("Pas de Turbo avec le fouet", v.first().message)
    }
}

/**
 * Base d'essai : le Connect, avec les seules capacités que le test veut éprouver. Elle sert à
 * vérifier que l'interface suit bien le codec, sans attendre qu'un vrai robot ait ces capacités.
 */
private class FakeCodec(
    private val levels: Int = Mcc.TEMPERATURE_LEVELS.size,
    private val reliable: Boolean = true,
    private val refused: Set<Operation> = emptySet(),
    private val speedMax: Int = 10,
) : app.toque.core.protocol.BoardCodec by ConnectCodec {
    override val maxSpeed: Int get() = speedMax
    override val temperatureLevelCount: Int get() = levels
    override val temperatureReliable: Boolean get() = reliable
    override fun supports(operation: Operation): Boolean = operation !in refused
    override fun accepts(
        operation: Operation,
        speed: Int,
        temperatureLevel: Int,
        direction: Direction,
        program: app.toque.core.protocol.BoardProgram?,
        smartTemperatureLevel: Int?,
        exactCelsius: Int?,
    ): Boolean = supports(operation) &&
        ConnectCodec.accepts(operation, speed, temperatureLevel, direction, program, smartTemperatureLevel, exactCelsius)

    override fun celsiusForLevel(level: Int): Int =
        if (level < Mcc.TEMPERATURE_LEVELS.size) Mcc.celsiusForLevel(level) else Mcc.celsiusForLevel(Mcc.TEMPERATURE_LEVELS.size - 1)
}
