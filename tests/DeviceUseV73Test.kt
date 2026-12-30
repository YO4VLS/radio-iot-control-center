package ro.radioiot.control

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

object DeviceUseV73Test {
    private fun refused(f: () -> Unit) = try { f(); null } catch (e: DeviceBusy) { e.owner }
    @JvmStatic fun main(args: Array<String>) {
        // The second user is refused and told who has the device; another device is not affected.
        val a = DeviceUse.take("usb:1", "receptorul SDR", 0); check(refused { DeviceUse.take("usb:1", "APRS", 0) } == "receptorul SDR" && DeviceUse.user("usb:1") == "receptorul SDR")
        DeviceUse.take("usb:2", "APRS", 0).use { check(DeviceUse.all().map { it.key } == listOf("usb:1", "usb:2")) }; check(DeviceUse.all().size == 1)
        // The same module does not take a USB device twice either.
        check(refused { DeviceUse.take("usb:1", "receptorul SDR", 0) } != null); a.close(); a.close(); check(DeviceUse.all().isEmpty())
        // A user that is just closing is waited for; one that stays is not waited for longer than asked.
        val b = DeviceUse.take("usb:1", "receptorul SDR", 0); val t = thread { Thread.sleep(150); b.close() }; val c = DeviceUse.take("usb:1", "emisia cu HackRF", 5000); check(c.owner == "emisia cu HackRF"); t.join()
        val from = System.nanoTime(); check(refused { DeviceUse.take("usb:1", "APRS", 200) } == "emisia cu HackRF"); check((System.nanoTime() - from) / 1_000_000 in 190..3000)
        // An old hold frees nothing after its place was taken.
        b.close(); check(DeviceUse.user("usb:1") == "emisia cu HackRF"); c.close()
        val x = DeviceUse.take("bt:1", "APRS", 0, true); val y = DeviceUse.take("bt:1", "APRS", 0, true); x.close(); check(DeviceUse.user("bt:1") == "APRS" && refused { DeviceUse.take("bt:1", "MeshCore", 0, true) } == "APRS"); y.close(); check(DeviceUse.all().isEmpty())
        // Many at once: never two of them together.
        val inside = AtomicInteger(); val worst = AtomicInteger(); val start = CountDownLatch(1)
        (1..8).map { n -> thread { start.await(); repeat(50) { DeviceUse.take("usb:9", "$n", 20_000).use { worst.accumulateAndGet(inside.incrementAndGet(), ::maxOf); Thread.yield(); inside.decrementAndGet() } } } }.also { start.countDown() }.forEach { it.join() }
        check(worst.get() == 1 && DeviceUse.all().isEmpty())
        println("PASS: device use")
    }
}
