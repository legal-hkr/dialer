package sh.hnet.dialer.diag

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.dialer.diag.Names.ConfigKind

class NamesTest {

    private val table = listOf(1 to "video", 4 to "hd", 8 to "wifi", 64 to "volte")

    @Test
    fun flagsNameEverySetBit() {
        assertEquals(listOf("hd", "volte"), Names.flags(68, table))
        assertEquals(emptyList<String>(), Names.flags(0, table))
    }

    @Test
    fun flagsKeepUnnamedBitsAsHex() {
        assertEquals(listOf("video", "0x300"), Names.flags(0x301, table))
    }

    @Test
    fun valueFallsBackToTheNumber() {
        assertEquals("wifi", Names.value(8, table))
        assertEquals("7", Names.value(7, table))
    }

    @Test
    fun configKindFromSuffix() {
        assertEquals(ConfigKind.BOOL, Names.configKind("carrier_volte_available_bool"))
        assertEquals(ConfigKind.STRING, Names.configKind("vvm_type_string"))
        assertEquals(ConfigKind.STRING_ARRAY, Names.configKind("emergency_number_prefix_string_array"))
        assertEquals(ConfigKind.INT_ARRAY, Names.configKind("carrier_nr_availabilities_int_array"))
        assertEquals(ConfigKind.INT, Names.configKind("vvm_port_number_int"))
        assertEquals(ConfigKind.LONG, Names.configKind("some_timer_long"))
        assertEquals(ConfigKind.BUNDLE, Names.configKind("imsvoice.config_bundle"))
        assertEquals(ConfigKind.UNKNOWN, Names.configKind("carrier_config_version"))
    }

    @Test
    fun histogramSortsByCountThenName() {
        assertEquals(listOf("b" to 3, "a" to 1, "c" to 1), Names.histogram(mapOf("c" to 1, "a" to 1, "b" to 3)))
    }
}
