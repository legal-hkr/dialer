package sh.hnet.dialer.diag

/** Pure helpers for the report: flag sets and values turned into names, carrier configuration keys read by their type suffix. */
object Names {

    /** The names of the bits set in [value]; bits without a name come out as hex, so nothing the platform adds later is lost. */
    fun flags(value: Int, table: List<Pair<Int, String>>): List<String> {
        var rest = value
        val names = buildList {
            for ((bit, name) in table) {
                if (bit != 0 && value and bit == bit) {
                    add(name)
                    rest = rest and bit.inv()
                }
            }
        }
        return if (rest == 0) names else names + ("0x" + rest.toString(16))
    }

    /** The name of one value from [table], else the number itself. */
    fun value(value: Int, table: List<Pair<Int, String>>): String = table.firstOrNull { it.first == value }?.second ?: value.toString()

    /** How a carrier configuration value is stored, from its key's suffix (CarrierConfigManager names every key by its type). */
    enum class ConfigKind { BOOL, INT, LONG, DOUBLE, STRING, STRING_ARRAY, INT_ARRAY, LONG_ARRAY, BOOL_ARRAY, BUNDLE, UNKNOWN }

    fun configKind(key: String): ConfigKind = when {
        key.endsWith("_string_array") -> ConfigKind.STRING_ARRAY
        key.endsWith("_int_array") -> ConfigKind.INT_ARRAY
        key.endsWith("_long_array") -> ConfigKind.LONG_ARRAY
        key.endsWith("_bool_array") || key.endsWith("_boolean_array") -> ConfigKind.BOOL_ARRAY
        key.endsWith("_bool") || key.endsWith("_boolean") -> ConfigKind.BOOL
        key.endsWith("_int") -> ConfigKind.INT
        key.endsWith("_long") -> ConfigKind.LONG
        key.endsWith("_double") -> ConfigKind.DOUBLE
        key.endsWith("_string") -> ConfigKind.STRING
        key.endsWith("_bundle") -> ConfigKind.BUNDLE
        else -> ConfigKind.UNKNOWN
    }

    /** A count per name, sorted by the count, for histograms of the call log. */
    fun histogram(counts: Map<String, Int>): List<Pair<String, Int>> = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }
}
