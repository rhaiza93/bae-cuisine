package app.toque.core.machine

import app.toque.core.i18n.tr
import app.toque.core.protocol.BoardCodec

/**
 * Ce que l'interface a le droit de **proposer** sur la base réellement pilotée.
 *
 * L'interface ne doit jamais comparer un nom de modèle : elle demande ici si la base exécuterait le
 * réglage, et la réponse vient du codec ([BoardCodec.supports], [BoardCodec.accepts]) via les
 * règles de [SafetyPolicy]. Un bouton que la base refuserait est masqué, pas seulement refusé à
 * l'appui.
 *
 * Seuls les refus **venant de la base** ([BOARD_CODES]) masquent : les autres (contenu chaud, durée,
 * couvercle…) dépendent de l'état du moment et restent des refus motivés au démarrage. Masquer
 * « Turbo » parce que le bol est chaud priverait l'utilisateur de l'explication.
 */
object BoardOffer {

    /**
     * Codes de refus qui viennent de la base. Les deux premiers sortent du croisement avec le codec
     * (cf. [SafetyPolicy.checkSetting]) ; les deux bornes `*_range` aussi, puisqu'elles sont
     * calculées sur `codec.maxSpeed` et `codec.temperatureLevelCount` — et [SafetyPolicy.checkSetting]
     * s'arrête dessus **avant** le croisement, si bien qu'un réglage hors bornes ne porterait
     * autrement aucun code de base et passerait pour accepté.
     */
    val BOARD_CODES = setOf("board_operation", "board_setting", "speed_range", "temp_range")

    /**
     * Motif du refus de la base pour ce programme, ou `null` si elle l'accepterait.
     *
     * Les phases de repos sont interrogées à part : [SafetyPolicy.checkSetting] rend la main sur
     * `isRest` sans croiser la base, donc une base qui refuserait l'arrêt passerait inaperçue.
     */
    fun boardRefusal(spec: JobSpec, codec: BoardCodec): Violation? {
        val onBoard = forBoard(spec, codec)
        for (p in onBoard.phases) if (p.setting.isRest) restRefusal(p.setting, codec)?.let { return it }
        return SafetyPolicy.checkJob(onBoard, HeatState(), codec).firstOrNull { it.code in BOARD_CODES }
    }

    /** Le réglage de repos lui-même, que la sécurité ne croise pas avec la base. */
    private fun restRefusal(setting: Setting, codec: BoardCodec): Violation? {
        val ok = codec.supports(setting.operation) &&
            codec.accepts(
                setting.operation, setting.speed, setting.temperatureLevel, setting.direction,
                setting.program, setting.smartTemperatureLevel,
            )
        return if (ok) null else Violation("board_setting", tr("Réglage refusé par la base moteur de ce robot"))
    }

    /**
     * Le même travail, dit comme cette base l'attend : chaque phase que la base refuse en réglage
     * libre se voit proposer le premier programme de sa table qui la décrive exactement.
     *
     * **Pourquoi ici et pas dans `Programs`.** Les programmes de `Programs` ne nomment aucun robot,
     * et c'est la règle du dépôt ; or le Connect refuse un `program` au lieu de l'ignorer. La
     * traduction vit donc à un seul endroit, que `MachineController.startJob` et [offers] consultent
     * tous les deux — sans quoi un bouton serait affiché puis refusé, ou l'inverse.
     *
     * Rien n'est élargi : le programme retenu doit déjà faire dire oui à [BoardCodec.accepts] pour la
     * vitesse, le sens et la température **de la phase**. Quand aucun ne convient, la phase repart
     * telle quelle et le refus reste motivé.
     */
    fun forBoard(spec: JobSpec, codec: BoardCodec): JobSpec =
        spec.copy(phases = spec.phases.map { Phase(forBoard(it.setting, codec), it.durationMs) })

    /** La même traduction, pour un réglage isolé. */
    fun forBoard(setting: Setting, codec: BoardCodec): Setting {
        // Programme déjà désigné, ou réglage que la base prend tel quel : rien à traduire.
        if (setting.program != null) return setting
        if (codec.accepts(
                setting.operation, setting.speed, setting.temperatureLevel, setting.direction,
                null, setting.smartTemperatureLevel,
            )
        ) {
            return setting
        }
        val program = codec.programsFor(setting.operation).firstOrNull {
            codec.accepts(
                setting.operation, setting.speed, setting.temperatureLevel, setting.direction,
                it, setting.smartTemperatureLevel,
            )
        } ?: return setting
        return setting.copy(program = program)
    }

    /**
     * Le même réglage, chauffé à [celsius] sur cette base, ou `null` si elle ne sait pas tenir cette
     * température.
     *
     * Pont entre les deux tables : quand la table de l'application a le degré demandé, le cran suffit
     * ; sinon (les 40 °C du Smart) on garde le cran de l'application le plus proche en dessous et on
     * joint le cran de la table du fil, ce que `SmartCodec.refusal` exige d'être cohérent.
     */
    fun withTemperature(setting: Setting, celsius: Int, codec: BoardCodec): Setting? {
        val appLevel = codec.levelForCelsius(celsius)
        if (appLevel >= 0) return setting.copy(temperatureLevel = appLevel, smartTemperatureLevel = null)
        val boardLevel = codec.boardTemperaturesC.indexOf(celsius)
        if (boardLevel < 0) return null
        return setting.copy(temperatureLevel = codec.levelAtMost(celsius), smartTemperatureLevel = boardLevel)
    }

    /**
     * Le degré de la table de **la base** le plus proche de [askedC] sans le dépasser, 0 (sans chauffe)
     * au pire. Une recette peut demander 42 °C, que ni l'une ni l'autre table ne tient : passer par la
     * table de l'application ferait retomber à 37 °C un Smart qui sait tenir 40 °C.
     */
    fun boardDegreeAtMost(askedC: Int, codec: BoardCodec): Int =
        codec.boardTemperaturesC.lastOrNull { it <= askedC } ?: 0

    /** Le programme peut-il être proposé sur cette base. */
    fun offers(spec: JobSpec, codec: BoardCodec): Boolean = boardRefusal(spec, codec) == null

    /**
     * Le réglage isolé peut-il être proposé (le Turbo n'est pas un [JobSpec] : il se pilote à
     * l'appui). Le contenu est supposé froid et le mixage chaud accepté : on ne veut ici que l'avis
     * de la base.
     */
    fun offersSetting(setting: Setting, kind: JobKind, codec: BoardCodec, accessory: Accessory = Accessory.BLADE): Boolean =
        forBoard(setting, codec).let { s ->
            if (s.isRest) restRefusal(s, codec) == null
            else SafetyPolicy.checkSetting(s, kind, accessory, HeatState(), true, codec)
                .none { it.code in BOARD_CODES }
        }

    /** Le Turbo tel que l'interface le déclenche. */
    fun offersTurbo(codec: BoardCodec): Boolean =
        offersSetting(Programs.turboSetting(), JobKind.TURBO, codec)

    /**
     * Une température lue sur cette base peut-elle être comprise comme « le contenu est froid ».
     * Faux sur une base qui renvoie 0 °C à l'arrêt quelle que soit la chaleur du bol : l'interface
     * doit alors écrire « inconnue », jamais un zéro qui se lirait comme froid.
     */
    fun coldIsReadable(codec: BoardCodec, measuredC: Int): Boolean =
        codec.temperatureReliable || measuredC > 0

    /**
     * Texte à écrire **à la place** de la température mesurée quand elle ne veut rien dire sur cette
     * base, ou `null` quand elle peut s'écrire telle quelle. Un seul endroit pour tous les écrans qui
     * affichent la température du contenu : sinon l'un d'eux finit par écrire « < 37° » sur un bol
     * bouillant. « chaud ? » tant que le contrôleur présume le contenu chaud (`contentMayBeHot`).
     */
    fun unreadableTemp(codec: BoardCodec, s: Snapshot): String? = when {
        coldIsReadable(codec, s.actualTempC) -> null
        s.contentMayBeHot -> tr("chaud ?")
        else -> tr("inconnue")
    }
}
