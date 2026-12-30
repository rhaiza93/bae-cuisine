package app.toque.core

import app.toque.core.json.Json
import app.toque.core.json.double
import app.toque.core.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTest {
    /** COOK-M3 : NaN/Infinity n'existent pas en JSON : écrits tels quels, le fichier devenait illisible. */
    @Test fun nonFiniteNumbersAreWrittenAsNull() {
        val text = Json.write(linkedMapOf("a" to Double.NaN, "b" to Double.POSITIVE_INFINITY, "c" to 1.5f / 0f, "d" to 2.5))
        assertEquals(mapOf("a" to null, "b" to null, "c" to null, "d" to 2.5), Json.parse(text))
    }

    @Test fun nonFiniteStringsAreNotNumbers() {
        assertNull(mapOf<String, Any?>("r" to "NaN").double("r"))
        assertNull(mapOf<String, Any?>("r" to "Infinity").double("r"))
        assertEquals(1.5, mapOf<String, Any?>("r" to "1,5").double("r"))
        assertNull(mapOf<String, Any?>("r" to "NaN").int("r"))
        assertNull(mapOf<String, Any?>("r" to "1e999").int("r"))
        assertNull((Json.parse("{\"r\": 1e999}") as Map<String, Any?>).int("r"))
        assertEquals(2, mapOf<String, Any?>("r" to "2,7").int("r"))
    }

    /** COOK-B1 : un fichier enregistré par un éditeur Windows commence souvent par un BOM. */
    @Test fun leadingByteOrderMarkIsIgnored() {
        assertEquals(mapOf("a" to 1L), Json.parse("\uFEFF{\"a\": 1}"))
    }

    /** COOK-M2 : « [[[[… » provoquait un StackOverflowError (non rattrapé par les catch (Exception)). */
    @Test fun deepNestingIsAParseErrorNotAStackOverflow() {
        assertThrows(Json.ParseException::class.java) { Json.parse("[".repeat(100_000)) }
        assertThrows(Json.ParseException::class.java) { Json.parse("{\"a\":".repeat(100_000)) }
    }

    @Test fun depthLimitCanBeLowered() {
        assertEquals(listOf(listOf(listOf(1L))), Json.parse("[[[1]]]", maxDepth = 3))
        assertThrows(Json.ParseException::class.java) { Json.parse("[[[1]]]", maxDepth = 2) }
    }
}
