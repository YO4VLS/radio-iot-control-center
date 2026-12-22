package ro.radioiot.control

import android.content.Context
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream

/** Marketing names for announced model codes. A code that is not listed stays as announced. */
class ModelNames private constructor(private val phones: Map<String, String>, private val apple: Map<String, String>, private val mi: Map<Int, Pair<String, String>>) {
    val size get() = phones.size + apple.size + mi.size
    /** "SM-S918B" or "SM-S918B/DS" to "Samsung Galaxy S23 Ultra". */
    fun phone(code: String): String? { val k = code.trim().uppercase(Locale.ROOT); return phones[k] ?: phones[k.substringBefore('/')] }
    /** "iPhone14,5" to "iPhone 13". */
    fun apple(code: String): String? = apple[code.trim()]
    fun mi(product: Int): Pair<String, String>? = mi[product]
    fun friendly(code: String): String? = apple(code) ?: phone(code)
    companion object {
        /** Set once the bundled table is read; identification works without it, only with fewer names. */
        @Volatile var table: ModelNames? = null
        fun load(c: Context) { if (table == null) runCatching { c.assets.open("device_models.tsv.gz").use(::read) }.onSuccess { table = it } }
        fun read(input: InputStream): ModelNames {
            val p = HashMap<String, String>(); val a = HashMap<String, String>(); val m = HashMap<Int, Pair<String, String>>()
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).useLines { lines -> lines.take(60000).forEach { l ->
                val f = l.split('\t')
                when { f.size < 3 -> {}; f[0] == "P" -> p[f[1]] = f[2]; f[0] == "A" -> a[f[1]] = f[2]; f[0] == "M" && f.size > 3 -> f[1].toIntOrNull(16)?.let { m[it] = f[2] to f[3] } }
            } }
            return ModelNames(p, a, m)
        }
    }
}
