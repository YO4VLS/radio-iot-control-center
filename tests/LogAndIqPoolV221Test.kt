package ro.radioiot.control

/** v0.22.1: receiver buffer size regression and redaction of credentials in the shareable log. */
object LogAndIqPoolV221Test {
    @JvmStatic fun main(args: Array<String>) {
        for (size in listOf(16384, 65536)) {
            val pool = iqBlockPool(50, size)
            check(pool.size == 50 && pool.all { it.size == size }) { "IQ pool has wrong blocks: ${pool.map { it.size }.distinct()}" }
            check(pool.map { System.identityHashCode(it) }.distinct().size == 50) { "IQ pool shares a buffer" }
            val block = pool.poll()!!
            check(SdrFft().spectrum(block).size == 1024)
            check(SdrDemodulator(250000, RxMode.NFM).process(block).isNotEmpty())
        }
        check(runCatching { iqBlockPool(50, 3) }.isFailure)

        val secret = "S3cr3tValue"
        listOf(
            "Authorization: Bearer $secret", "authorization=Basic $secret", "\"Authorization\": \"Bearer $secret\"",
            "header Bearer $secret", "http://user:$secret@192.0.2.1/x", "mqtt://$secret@broker.invalid",
            "password=$secret", "password: \"two words $secret\"", "{\"access_token\":\"$secret\"}", "refresh_token=$secret&x=1",
            "api_key=$secret", "client_secret: $secret", "user N0CALL pass $secret vers app", "passcode $secret", "parola: $secret"
        ).forEach { check(secret !in AppLog.redact(it)) { "Credential kept: ${AppLog.redact(it)}" } }
        check(AppLog.redact("user N0CALL pass 12345 vers app") == "user N0CALL pass *** vers app")
        // Diagnostic text must stay readable.
        listOf("oprit: Receptorul USB a fost deconectat", "pornire RTL-TCP · NFM · 98500000 Hz · rată 250000",
            "conectat vid=0bda pid=2838 clasă=0", "https://api.met.no/weatherapi", "logresp N0CALL unverified, server test")
            .forEach { check(AppLog.redact(it) == it) { "Altered: ${AppLog.redact(it)}" } }
        println("PASS v0.22.1: IQ pool block size, FFT/demodulator on pooled blocks, log redaction")
    }
}
