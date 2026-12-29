package ro.radioiot.control

object BetaLogV361Test {
    @JvmStatic fun main(args: Array<String>) {
        val a = AppLog::anonymous
        check(a("nod AA:BB:CC:DD:EE:FF la 192.0.2.45") == "nod AA:BB:CC:**:**:** la *.*.*.45") { a("nod AA:BB:CC:DD:EE:FF la 192.0.2.45") }
        check(a("lângă 45.12345, 25.54321 acum") == "lângă [poziție] acum") { a("lângă 45.12345, 25.54321 acum") }
        check(a("fe80::1:2:3:4 și test@example.org") == "[IPv6] și [e-mail]") { a("fe80::1:2:3:4 și test@example.org") }
        check(a("cheie " + "ab".repeat(32)) == "cheie ababab…")
        // Values needed to understand a problem stay as they are.
        listOf("v0.36.1 pornit 09:12:33.123", "145.6500 MHz, tentativa 3", "vid=0bda pid=2838", "MTU 247, cod 133", "2026-12-24 08:50:18.045 | APP | pe ecran").forEach { check(a(it) == it) { "Altered: ${a(it)}" } }

        listOf("10 eșuate", "10 erori", "0 eșuate • timeout USB", "0 erori, acces refuzat", "Fără erori • server indisponibil", "Conectare eșuată", "Nodul nu a răspuns", "Eroare pagină: net::ERR", "Server indisponibil • reîncerc", "Certificat HTTPS invalid").forEach { check(AppLog.soundsLikeFailure(it)) { "Missed: $it" } }
        listOf("Istoric erori", "240 citiri bune, 0 eșuate, 0 deconectări", "0 failed", "0 erori", "Conectat", "Nicio eroare înregistrată.", "Fără erori", "12 receptoare", "Caut…").forEach { check(!AppLog.soundsLikeFailure(it)) { "False alarm: $it" } }

        val g = AppLog.group(listOf("2026-12-24 08:00:00.000 | WEB | cod 5 după 10 ms", "2026-12-24 08:01:00.000 | SDR | oprit", "2026-12-24 08:02:00.000 | WEB | cod 5 după 99 ms", "linie ruptă"))
        check(g.size == 2 && g[0].area == "WEB" && g[0].times == 2 && g[0].text.endsWith("99 ms") && g[1].times == 1) { "Grouping" }
        AppLog.problem("X", "no application yet"); AppLog.shown("eroare") // must be harmless before the start

        check(ExitText.describe(5, 11, false).let { it.second && "nativ" in it.first } && ExitText.describe(6, 0, true).second && !ExitText.describe(10, 0, true).second)
        check(!ExitText.describe(3, 0, false).second && ExitText.describe(3, 0, true).second && ExitText.describe(99, 0, false).first.contains("99"))
        val trace = "x\n\"main\" prio=5 tid=1 Blocked\n  | group=\"main\"\n  at ro.radioiot.control.A.b(A.kt:3)\n  - waiting to lock <0x1>\n  at android.os.Handler.c(H.java:1)\n\n\"other\" prio=5\n  at z.z(Z)"
        check(ExitText.mainThread(trace) == "ro.radioiot.control.A.b(A.kt:3) <- - waiting to lock <0x1> <- android.os.Handler.c(H.java:1)") { ExitText.mainThread(trace) }
        check(ExitText.mainThread("nothing") == "")
        val tomb = byteArrayOf(1, 2) + "SIGSEGV".toByteArray() + byteArrayOf(0, 9) + "/data/app/lib/librtl.so".toByteArray() + byteArrayOf(3) + "random text".toByteArray() + byteArrayOf(0)
        check(ExitText.readable(tomb) == "SIGSEGV, librtl.so") { ExitText.readable(tomb) }
        println("Beta log: anonymization, failure words, grouping, exit reasons: OK")
    }
}
