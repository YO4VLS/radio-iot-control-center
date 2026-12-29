package ro.radioiot.control

import org.json.JSONObject

object ResourceSnapshotTest {
    @JvmStatic fun main(args: Array<String>) {
        val sample = ResourceSnapshot(75, 26, 10_000, 12_500, 4L shl 30, 8L shl 30,
            16L shl 20, 256L shl 20, null, 321, 0, null, null)
        val report = JSONObject(sample.json())
        check(report.keys().asSequence().toSet() == setOf("schema", "build", "api", "metrics"))
        val metrics = report.getJSONObject("metrics")
        check(metrics.length() == 12)
        check(metrics.getJSONObject("ram_available").getLong("value") == 4096L)
        check(metrics.getJSONObject("cpu_percent_one_core").getDouble("value") == 125.0)
        check(metrics.getJSONObject("cpu_percent_one_core").getString("status") == "estimat")
        check(metrics.getJSONObject("thermal_status").isNull("value"))
        check(metrics.getJSONObject("battery_c").getDouble("value") == 32.1)
        check(metrics.getJSONObject("usb_count").getInt("value") == 0)
        check("severă" !in sample.text())
        val hot = sample.copy(thermal = 4, iqLost = 12, iqRate = 2048000, elapsedMs = 0)
        check("severă" in hot.text() && "Pierderi" in hot.text())
        check(JSONObject(hot.json()).getJSONObject("metrics").getJSONObject("cpu_percent_one_core").isNull("value"))
        for (key in metrics.keys().asSequence().toSet()) {
            val m = metrics.getJSONObject(key)
            check(m.keys().asSequence().toSet() == setOf("status", "value", "unit"))
            check(m.isNull("value") || m.get("value") is Number)
        }
    }
}
