package ro.radioiot.control

import android.hardware.usb.*
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Native receive-only USB transport, based on the documented HackRF vendor requests.
 * Signed 8-bit IQ is converted to the unsigned format used by the existing DSP.
 * No TX mode or antenna bias is enabled by this driver; the receive amplifier only on request.
 */
class HackRfRx private constructor(
    private val connection: UsbDeviceConnection, private val iface: UsbInterface,
    private val endpoint: UsbEndpoint, private val rate: Int, queued: Boolean, private val held: DeviceUse.Hold
): InputStream() {
    @Volatile private var closed = false
    /** Only for continuous reception, where a single thread reads, moves and closes the receiver. */
    private var pump = if (queued) UsbPump(AndroidUsbQueue(connection, endpoint)) else null
    private var pumping = false
    /** False when each transfer is asked for only after the previous one, so that samples can be lost between them. */
    val continuous get() = pump != null
    /** Grows at every place where the stream was started again. */
    var breaks = 0L
        private set
    private fun out(request: Int, value: Int = 0, index: Int = 0, bytes: ByteArray? = null) {
        val n = bytes?.size ?: 0
        check(connection.controlTransfer(0x40, request, value, index, bytes, n, 1500) == n) {
            "HackRF: comanda USB $request a eșuat"
        }
    }
    private fun gain(request:Int, value:Int) {
        val b=ByteArray(1)
        check(connection.controlTransfer(0xc0,request,0,value,b,1,1500)==1 && b[0].toInt()!=0) {
            "HackRF: gain $request / $value respins"
        }
    }
    private fun setup(hz:Long, rate:Int, lna:Int, vga:Int, ppm:Double) {
        require(hz in 1_000_000L..6_000_000_000L && rate in 2_000_000..20_000_000)
        require(lna in 0..40 && lna%8==0 && vga in 0..62 && vga%2==0)
        out(1,0) // idle
        out(17,0) // RF amplifier off
        out(23,0) // antenna bias off
        out(6,bytes=le(rate,1))
        val filter= intArrayOf(1750000,2500000,3500000,5000000,5500000,6000000,7000000,8000000,9000000,10000000,12000000,14000000)
            .lastOrNull{it<=rate*0.75}?:1750000
        out(7,filter and 65535,filter ushr 16)
        val lo=FreqCorrection.command(hz,ppm)
        out(16,bytes=le((lo/1_000_000).toInt(),(lo%1_000_000).toInt()))
        gain(19,lna);gain(20,vga)
        out(1,1) // receive only
    }
    /** Moves the receiver without stopping it; samples already on the way belong to the old frequency. */
    fun retune(hz:Long){require(hz in 1_000_000L..6_000_000_000L);check(!closed){"HackRF închis"};out(16,bytes=le((hz/1_000_000).toInt(),(hz%1_000_000).toInt()));if(pumping)pump?.flush()}
    /** Changes both receive gains while the samples keep coming. */
    fun gains(lna:Int,vga:Int){require(lna in 0..40&&lna%8==0&&vga in 0..62&&vga%2==0);check(!closed){"HackRF închis"};gain(19,lna);gain(20,vga)}
    @Volatile private var amp=false
    /** Input amplifier, about 11 dB. The firmware switches it off when reception stops. */
    fun amplifier(on:Boolean){check(!closed){"HackRF închis"};out(17,if(on)1 else 0);amp=on}
    /** Read-only questions for the diagnostics page; null when the firmware does not know the request. */
    fun ask(request:Int,len:Int):ByteArray?{val b=ByteArray(len);val n=connection.controlTransfer(0xc0,request,0,0,b,len,1000);return if(n>0)b.copyOf(n) else null}
    internal var transferRetries = 0L
        private set
    internal fun shortfalls(): Long? {
        val raw = connection.rawDescriptors ?: return null
        if (raw.size < 14) return null
        val api = (raw[12].toInt() and 255) or ((raw[13].toInt() and 255) shl 8)
        if (api < 0x0106) return null
        val state = ask(41, 40)?.takeIf { it.size == 40 } ?: return null
        return ByteBuffer.wrap(state).order(ByteOrder.LITTLE_ENDIAN).getInt(16).toLong() and 0xffffffffL
    }
    override fun read():Int { val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255 }
    override fun read(b:ByteArray,off:Int,len:Int):Int{
        if(len==0)return 0
        if(closed)return -1
        val n=if(pump!=null)readQueued(b,off,len) else readSingle(b,off,len)
        for(i in off until off+maxOf(n,0))b[i]=(b[i].toInt() xor 0x80).toByte()
        return n
    }
    private fun restart(){out(1,0);out(1,1);if(amp)out(17,1)}
    private fun readQueued(b:ByteArray,off:Int,len:Int):Int{
        val p=pump!!;var tries=0
        while(true){
            if(!pumping){
                if(!p.start(UsbPump.sizeFor(rate,if(android.os.Build.VERSION.SDK_INT>=28)chunk else SMALL))){
                    AppLog.note("HACKRF","Telefonul nu acceptă mai multe transferuri USB; citesc câte unul");p.close();pump=null;return readSingle(b,off,len)
                }
                pumping=true
            }
            val n=p.read(b,off,len,1800)
            if(n>0){if(tries>0)AppLog.note("HACKRF","Flux reluat după $tries încercări");return n}
            if(closed)return -1
            if(n==0)error("HackRF: flux IQ absent (USB timeout)")
            // A transfer that fails at once is a hiccup of the USB host, not silence: the stream is started again.
            p.stop();pumping=false;breaks++;transferRetries++
            if(++tries>4)error("HackRF: transferul USB este respins")
            Thread.sleep(25L*tries);runCatching{restart()}
        }
    }
    private fun readSingle(b:ByteArray,off:Int,len:Int):Int{
        var n=0;var tries=0
        while(true){
            val at=System.nanoTime();val size=if(android.os.Build.VERSION.SDK_INT>=28)chunk else SMALL;n=connection.bulkTransfer(endpoint,b,off,minOf(len,size),1800)
            // A transfer that fails at once is a hiccup of the USB host, not silence: the stream is started again.
            if(n>0||closed||System.nanoTime()-at>1_000_000_000L||++tries>4)break
            transferRetries++
            // Some phones have no memory for one large USB transfer; a smaller one passes. The size stays for the next openings.
            if(size>SMALL&&len>SMALL){chunk=size/2;AppLog.note("HACKRF","Transfer USB de $size octeți refuzat; încerc ${size/2}")}
            Thread.sleep(25L*tries);if(tries>1)runCatching{restart()}
        }
        if(tries in 1..4&&n>0)AppLog.note("HACKRF","Flux reluat după $tries încercări")
        if(n<=0) { if(closed)return -1; error(if(tries>4)"HackRF: transferul USB este respins" else "HackRF: flux IQ absent (USB timeout)") }
        return n
    }
    @Synchronized override fun close(){
        if(closed)return
        closed=true
        pump?.let{runCatching{it.close()}};pump=null;pumping=false
        if(amp)runCatching{out(17,0)}
        runCatching{out(1,0)}
        runCatching{connection.releaseInterface(iface)}
        connection.close();held.close()
    }
    companion object {
        private const val SMALL=16384
        @Volatile private var chunk=131072
        fun matches(d:UsbDevice)=d.vendorId==0x1d50&&d.productId==0x6089
        fun le(vararg ints:Int):ByteArray=ByteBuffer.allocate(4*ints.size).order(ByteOrder.LITTLE_ENDIAN).apply{ints.forEach{putInt(it)}}.array()
        fun open(manager:UsbManager,d:UsbDevice,hz:Long,rate:Int,lna:Int,vga:Int,ppm:Double=0.0,queued:Boolean=false,user:String="receptorul SDR"):HackRfRx{
            require(matches(d)){"Doar HackRF One (1D50:6089)"}
            require(manager.hasPermission(d)){"Acordă acces USB"}
            val iface=(0 until d.interfaceCount).map{d.getInterface(it)}.firstOrNull{f->
                (0 until f.endpointCount).any{val e=f.getEndpoint(it);e.address==0x81&&e.type==UsbConstants.USB_ENDPOINT_XFER_BULK}
            }?:error("Endpoint HackRF 0x81 absent")
            val ep=(0 until iface.endpointCount).map{iface.getEndpoint(it)}.first{it.address==0x81}
            val held=DeviceUse.take(d,user);val conn=try{manager.openDevice(d)?:error("Nu pot deschide HackRF")}catch(e:Exception){held.close();throw e}
            try{
                check(conn.claimInterface(iface,true)){"HackRF este ocupat de altă aplicație"}
                return HackRfRx(conn,iface,ep,rate,queued,held).apply{setup(hz,rate,lna,vga,ppm)}
            }catch(e:Exception){runCatching{conn.controlTransfer(0x40,1,0,0,null,0,1000)};conn.close();held.close();throw e}
        }
    }
}
