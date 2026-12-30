package app.toque.core

import app.toque.core.protocol.Direction
import app.toque.core.protocol.Mcc
import app.toque.core.protocol.MccProtocolException
import app.toque.core.protocol.MccStreamParser
import app.toque.core.protocol.Operation
import app.toque.core.protocol.SmartCodec
import app.toque.core.protocol.Telemetry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtocolTest {
    private fun resource(name: String): List<String> =
        javaClass.getResourceAsStream("/mcc/$name")!!.bufferedReader().use { r ->
            r.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        }

    private fun fields(s: Telemetry): String = listOf(
        s.status, s.motorHeaterState, s.motorOn, s.heaterOn, s.scaleStable, s.direction.androidValue,
        s.errorDetected, s.errorCode, s.androidErrorCode, s.aboveTargetTemperature, s.bowlNtcDetected,
        s.lidOpen, s.extendedState, s.targetSpeedLevel, s.targetRpm, s.actualRpm, s.targetTemperatureLevel,
        s.targetTemperature, s.actualTemperature, s.weight, s.firmwareVersion, s.scaleStateRaw, s.scaleState,
        s.calibrationStep, s.unknownByte24, s.actualSpeedLevel, s.targetSpeedLevelSigned,
        s.targetTemperatureLevelSigned, s.unknownByte24Signed, s.androidScaleState,
    ).joinToString("\t")

    @Test fun goldenTxVectors() {
        for (line in resource("golden_tx_292.tsv")) {
            val c = line.split('\t')
            val raw = Mcc.encodeTx(
                Operation.values().single { it.wire == c[0].toInt() }, c[1].toInt(), c[2].toInt(),
                Direction.values().single { it.androidValue == c[3].toInt() }, c[4] == "1",
            )
            assertEquals(c[5], Mcc.hex(raw))
        }
    }

    @Test fun goldenRxVectors() {
        val lines = resource("golden_rx_292.tsv")
        assertTrue(lines.size > 200)
        for (line in lines) {
            val split = line.indexOf('\t')
            assertEquals(line.substring(split + 1), fields(Mcc.decodeRx(Mcc.parseHex(line.substring(0, split)))))
        }
    }

    @Test fun everySingleBitMutationIsRejected() {
        val original = Mcc.parseHex(resource("golden_rx_292.tsv").first().substringBefore('\t'))
        for (i in original.indices) for (bit in 0..7) {
            val changed = original.copyOf()
            changed[i] = (changed[i].toInt() xor (1 shl bit)).toByte()
            try {
                Mcc.decodeRx(changed)
                fail("mutation $i/$bit acceptée")
            } catch (_: MccProtocolException) {
            }
        }
    }

    @Test fun encoderRejectsOutOfRange() {
        for (bad in listOf(-1, 11)) try {
            Mcc.encodeTx(speed = bad); fail()
        } catch (_: IllegalArgumentException) {
        }
        try {
            Mcc.encodeTx(temperatureLevel = 20); fail()
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun streamResynchronises() {
        val raw = Mcc.parseHex(resource("golden_rx_292.tsv").first().substringBefore('\t'))
        for (cut in 1..26) {
            val p = MccStreamParser()
            assertTrue(p.feed(raw.copyOfRange(0, cut)).isEmpty())
            assertArrayEquals(raw, p.feed(raw.copyOfRange(cut, 27)).single())
            assertEquals(0, p.bufferedBytes)
        }
        val p = MccStreamParser()
        val bad = raw.copyOf()
        bad[25] = (bad[25].toInt() xor 1).toByte()
        val frames = p.feed(byteArrayOf(1, 2, 3) + bad + raw + raw)
        assertEquals(2, frames.size)
        assertTrue(p.invalidFrames > 0)
        p.feed(ByteArray(10_000) { 0x55 })
        assertTrue(p.bufferedBytes <= 26)
    }

    /*
     * Trame d'état mesurée sur un Monsieur Cuisine Smart SKMS 1200 A1 (firmware base 3090), pendant une cuisson
     * manuelle : vitesse 2, consigne 90 °C, eau à 45 °C, poids 2465 g. 53 octets, début 0xAA, longueur 0x0034,
     * somme des octets 1 à 51 en dernier. Recopiée à l'octet près : ses champs se lisent aux positions de
     * [SmartCodec] (voir smartStatusFrameDecodesItsMeasuredFields).
     */
    private val smartRx = Mcc.parseHex(
        "AA 00 34 01 0F 00 00 2F 08 02 0C 12 00 00 00 00 00 0C 00 00 00 2D 00 00 00 04 00 00 " +
            "01 00 00 00 09 A1 02 00 00 00 00 00 03 00 00 00 00 00 00 00 00 00 00 00 88",
    )

    /** La même trame avec un autre numéro de séquence (octet 7), somme recalculée. */
    private val smartRxNext = smartRx.copyOf().also {
        it[7] = 0x30
        it[52] = smartSum(it).toByte()
    }

    private fun smartSum(raw: ByteArray): Int = (1 until 52).sumOf { raw[it].toInt() and 0xFF } and 0xFF

    private fun smartParser() = MccStreamParser(53, intArrayOf(0xAA, 0x00, 0x34)) { raw ->
        if ((raw[52].toInt() and 0xFF) != smartSum(raw)) throw MccProtocolException("somme de contrôle")
    }

    @Test fun smartStreamReassemblesFragments() {
        assertEquals(53, smartRx.size)
        for (cut in 1..52) {
            val p = smartParser()
            assertTrue(p.feed(smartRx.copyOfRange(0, cut)).isEmpty())
            assertEquals(cut, p.bufferedBytes)
            assertArrayEquals(smartRx, p.feed(smartRx.copyOfRange(cut, 53)).single())
            assertEquals(0, p.bufferedBytes)
            assertEquals(0L, p.discardedBytes)
            assertEquals(0L, p.invalidFrames)
        }
    }

    @Test fun smartStreamAcceptsBackToBackFrames() {
        val p = smartParser()
        val frames = p.feed(smartRx + smartRxNext)
        assertEquals(2, frames.size)
        assertArrayEquals(smartRx, frames[0])
        assertArrayEquals(smartRxNext, frames[1])
        assertEquals(0L, p.discardedBytes)
        assertEquals(0L, p.invalidFrames)
    }

    @Test fun smartStreamResynchronisesAfterLeadingGarbage() {
        // Octet parasite quelconque : écarté sans compter de trame invalide.
        val noise = smartParser()
        assertArrayEquals(smartRx, noise.feed(byteArrayOf(0x13) + smartRx).single())
        assertEquals(1L, noise.discardedBytes)
        assertEquals(0L, noise.invalidFrames)

        // Faux octet de début : la longueur qui suit ne correspond pas.
        val falseStart = smartParser()
        assertArrayEquals(smartRx, falseStart.feed(byteArrayOf(0xAA.toByte()) + smartRx).single())
        assertEquals(1L, falseStart.discardedBytes)
        assertEquals(1L, falseStart.invalidFrames)

        // Octet de début corrompu : la trame est perdue, la suivante passe.
        val badStart = smartParser()
        val headless = smartRx.copyOf().also { it[0] = 0x2A }
        assertArrayEquals(smartRxNext, badStart.feed(headless + smartRxNext).single())
        assertEquals(53L, badStart.discardedBytes)
    }

    /**
     * La trame d'état mesurée, lue par le décodeur du Smart : chaque champ à la position que [SmartCodec]
     * lit retrouve la valeur relevée pendant la mesure (cuisson manuelle vitesse 2, consigne 90 °C, eau à
     * 45 °C, bol posé, 2465 g, base 3090). Un vecteur décalé d'un octet n'y résiste pas.
     */
    @Test fun smartStatusFrameDecodesItsMeasuredFields() {
        val t = SmartCodec().decodeRx(smartRx)
        assertEquals(3090, t.firmwareVersion)
        assertEquals(2, t.targetSpeedLevel)
        assertEquals(90, t.targetTemperature)
        assertEquals(45, t.actualTemperature)
        assertEquals(2465, t.weight)
        assertTrue(t.motorOn && t.heaterOn)
        assertTrue(t.bowlPresent && !t.lidOpen)
        assertEquals(emptyList<String>(), t.warnings)
    }

    @Test fun smartStreamRejectsBadChecksum() {
        val p = smartParser()
        val bad = smartRx.copyOf().also { it[21] = (it[21].toInt() xor 1).toByte() }
        assertArrayEquals(smartRxNext, p.feed(bad + smartRxNext).single())
        assertEquals(1L, p.invalidFrames)
        assertEquals(53L, p.discardedBytes)
        p.feed(ByteArray(10_000) { 0xAA.toByte() })
        assertTrue(p.bufferedBytes <= 52)
    }

    @Test fun temperatureTable() {
        assertEquals(17, Mcc.levelForCelsius(120))
        assertEquals(-1, Mcc.levelForCelsius(98))
        assertEquals(12, Mcc.levelAtMost(98))
        assertEquals(0, Mcc.levelAtMost(30))
        assertEquals(130, Mcc.celsiusForLevel(19))
    }
}
