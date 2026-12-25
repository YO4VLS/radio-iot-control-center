package ro.radioiot.control

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import java.time.Instant

/** A Home Assistant value that can be shown in the weather page. */
data class HaWeatherValue(val reading: WeatherReading, val name: String)

object HaWeather {
    private val attributes = listOf(Triple("temperature", "temperature_unit", "°C"), Triple("humidity", "", "%"), Triple("pressure", "pressure_unit", "hPa"), Triple("wind_speed", "wind_speed_unit", "km/h"))
    /** Sensors with a unit, and the current conditions of weather.* entities. */
    fun values(slot: Int, data: JSONArray): List<HaWeatherValue> = (0 until data.length()).flatMap { i ->
        val j = data.optJSONObject(i) ?: return@flatMap emptyList(); val a = j.optJSONObject("attributes") ?: return@flatMap emptyList(); val id = j.optString("entity_id"); val source = "HA ${slot + 1}"
        val name = a.optString("friendly_name").ifBlank { id }.take(80); val time = runCatching { Instant.parse(j.optString("last_updated")).toEpochMilli() }.getOrElse { runCatching { java.time.OffsetDateTime.parse(j.optString("last_updated")).toInstant().toEpochMilli() }.getOrDefault(0L) }
        if (id.startsWith("weather.")) attributes.mapNotNull { (key, unit, usual) -> if (!a.has(key) || a.isNull(key)) null else WeatherData.normalize(source, id, key, a.optDouble(key), if (unit.isBlank()) usual else a.optString(unit).ifBlank { usual }, time) }.map { HaWeatherValue(it, name) }
        else listOfNotNull(j.optString("state").toDoubleOrNull()?.let { WeatherData.normalize(source, id, a.optString("device_class").ifBlank { id }, it, a.optString("unit_of_measurement"), time) }).map { HaWeatherValue(it, name) }
    }
}

/** A weather sensor heard by the SDR receiver. */
data class HeardSensor(val name: String, val line: String, val at: Long, val times: Int, val checked: Boolean)

/** Which Home Assistant entities and which radio sensors the user wants in the weather page. */
object WeatherChoice {
    private var store: SharedPreferences? = null
    private val chosen = HashMap<String, Set<String>>(); private val names = HashMap<String, String>(); private val heard = LinkedHashMap<String, HeardSensor>(); private val seen = HashMap<Int, List<HaWeatherValue>>()
    @Synchronized fun open(context: Context) { if (store != null) return; val p = context.applicationContext.getSharedPreferences("weather-sources", Context.MODE_PRIVATE); store = p
        for ((k, v) in p.all) if (v is Set<*>) chosen[k] = v.filterIsInstance<String>().toSet() else if (k.startsWith("name:") && v is String) names[k.drop(5)] = v }
    private fun save(key: String, value: Set<String>?) { if (value == null) chosen.remove(key) else chosen[key] = value; store?.edit()?.apply { if (value == null) remove(key) else putStringSet(key, value) }?.apply() }

    /** null means every sensor, as before a choice is made. */
    @Synchronized fun haChosen(slot: Int): Set<String>? = chosen["ha$slot"]
    @Synchronized fun haSeen(slot: Int): List<HaWeatherValue> = seen[slot].orEmpty()
    fun chooseHa(slot: Int, ids: Set<String>?) { val list = synchronized(this) { save("ha$slot", ids); seen[slot].orEmpty() }; if (ids != null) WeatherData.drop { it.source == "HA ${slot + 1}" && it.id !in ids }; add(slot, list) }
    fun homeAssistant(slot: Int, data: JSONArray) { val list = HaWeather.values(slot, data); synchronized(this) { seen[slot] = list }; add(slot, list) }
    private fun add(slot: Int, list: List<HaWeatherValue>) { val ids = haChosen(slot); for (v in list) if (ids == null || v.reading.id in ids) { rename(v.reading.source + "|" + v.reading.id, v.name); WeatherData.add(v.reading) } }
    @Synchronized private fun rename(key: String, name: String) { if (names[key] == name) return; if (names.size > 1000) return; names[key] = name; store?.edit()?.putString("name:$key", name)?.apply() }
    @Synchronized fun label(r: WeatherReading): String = names[r.source + "|" + r.id] ?: r.id

    /** Neighbours' sensors are heard too, so a sensor is shown among the user's readings only after it is chosen. */
    fun radio(f: SensorFrame, now: Long) { val mine = synchronized(this) { val old = heard.remove(f.name); heard[f.name] = HeardSensor(f.name, f.line(), now, (old?.times ?: 0) + 1, f.checked); while (heard.size > 100) heard.remove(heard.keys.first()); f.name in chosen["radio"].orEmpty() }
        if (mine) f.readings("Radio", now).forEach(WeatherData::add) }
    @Synchronized fun heard(): List<HeardSensor> = heard.values.sortedByDescending { it.at }
    @Synchronized fun isMine(name: String) = name in chosen["radio"].orEmpty()
    @Synchronized fun mine(): Set<String> = chosen["radio"].orEmpty()
    fun setMine(name: String, mine: Boolean) { synchronized(this) { val s = chosen["radio"].orEmpty(); save("radio", if (mine) s + name else s - name) }; if (!mine) WeatherData.drop { it.source == "Radio" && (it.id == name || it.id == "$name / rafală") } }
}
