package ro.radioiot.control

import org.json.JSONObject

/** Numeric allowlist: no event text, device names, network addresses or radio identifiers. */
internal data class ResourceSnapshot(
    val build: Long, val api: Int, val elapsedMs: Long, val cpuMs: Long,
    val available: Long?, val total: Long?, val heap: Long, val heapMax: Long,
    val thermal: Int?, val batteryTenths: Int?, val usbCount: Int?,
    val iqRate: Long?, val iqLost: Long?
) {
    private data class Metric(
        val key: String, val label: String, val unit: String, val value: Number?, val estimate: Boolean = false
    ) {
        val status get() = when {
            value == null -> "indisponibil"
            estimate -> "estimat"
            else -> "măsurat"
        }
    }

    private fun mib(bytes: Long?) = bytes?.div(1_048_576)
    private fun metrics() = listOf(
        Metric("process_seconds", "Durată proces", "s", elapsedMs / 1000),
        Metric("cpu_ms", "Timp CPU proces", "ms", cpuMs),
        Metric("cpu_percent_one_core", "CPU mediu proces (100% = un nucleu)", "%",
            if (elapsedMs > 0) cpuMs * 100.0 / elapsedMs else null, true),
        Metric("ram_available", "RAM disponibilă", "MiB", mib(available)),
        Metric("ram_total", "RAM totală", "MiB", mib(total)),
        Metric("heap_used", "Memorie Java folosită", "MiB", mib(heap)),
        Metric("heap_max", "Limită memorie Java", "MiB", mib(heapMax)),
        Metric("thermal_status", "Stare termică Android", "cod", thermal?.takeIf { it in 0..6 }),
        Metric("battery_c", "Temperatura bateriei", "°C", batteryTenths?.div(10.0)),
        Metric("usb_count", "Dispozitive USB vizibile", "buc.", usbCount),
        Metric("iq_samples_s", "Flux IQ", "S/s", iqRate),
        Metric("iq_lost", "Eșantioane IQ pierdute în coada SDR", "buc.", iqLost)
    )

    fun text() = buildString {
        appendLine("Radio & IoT • build $build • Android API $api")
        for (m in metrics()) {
            val value = m.value
            append(m.label).append(" — ")
            if (value != null) {
                append(if (value is Double) "%.1f".format(java.util.Locale.ROOT, value) else value.toString())
                append(" ${m.unit} • ")
            }
            appendLine(m.status)
        }
        if (thermal in 3..6) appendLine("Stare termică severă. Oprește sarcinile intensive și lasă telefonul să se răcească.")
        if ((iqLost ?: 0) > 0) appendLine("Pierderi în coada IQ. Verifică încărcarea procesorului și testează o rată mai mică.")
    }.trimEnd()

    fun json(): String {
        val values = JSONObject()
        for (m in metrics()) values.put(m.key, JSONObject().put("value", m.value ?: JSONObject.NULL)
            .put("unit", m.unit).put("status", m.status))
        return JSONObject().put("schema", 1).put("build", build).put("api", api).put("metrics", values).toString(2)
    }
}
