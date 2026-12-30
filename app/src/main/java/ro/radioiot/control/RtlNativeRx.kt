package ro.radioiot.control

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import java.io.InputStream

/** Native RTL bridge: opens only an Android permission-granted FD.
 * The bundled driver is optional for Apache-only builds. Reader thread owns open/read/close.
 */
class RtlNativeRx private constructor(private val connection:UsbDeviceConnection,private val held:DeviceUse.Hold):InputStream(){
    private var handle=0L
    var description="RTL-SDR USB";private set
    private external fun nativeOpen(fd:Int,hz:Long,rate:Int,gain:Int,ppm:Int,direct:Int):Long
    private external fun nativeRead(handle:Long,data:ByteArray,off:Int,len:Int):Int
    private external fun nativeTune(handle:Long,hz:Long):Int
    private external fun nativeGain(handle:Long,tenths:Int):Int
    private external fun nativeInfo(handle:Long):String
    private external fun nativeStats(handle:Long):LongArray?
    private external fun nativeClose(handle:Long)
    override fun read():Int{val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255}
    @Synchronized override fun read(b:ByteArray,off:Int,len:Int):Int{
        if(len==0)return 0
        require(off>=0&&len>=0&&off<=b.size-len)
        if(handle==0L)return -1
        return nativeRead(handle,b,off,minOf(len,131072))
    }
    /** Samples thrown away because the application read too late, since the opening. */
    var late=0L;private set
    /** False when the phone refused several transfers at once and samples can be lost between two reads. */
    var continuous=true;private set
    /** Asks the driver; called by the reading thread after a block. True when samples are missing before or inside that block. */
    @Synchronized fun checkLate():Boolean{if(handle==0L)return false;val v=nativeStats(handle)?:return false;continuous=v[1]!=0L;val now=v[0]/2;val more=now>late;late=now;return more}
    /** Moves the receiver without closing it; called by the reading thread, between two reads. */
    @Synchronized fun retune(hz:Long){check(handle!=0L){"RTL-SDR închis"};val rc=nativeTune(handle,hz);check(rc==0){"RTL-SDR: acordul pe ${SdrTuning.mhz(hz)} MHz a eșuat ($rc)"}}
    /** Null gives the gain back to the tuner. */
    @Synchronized fun gain(tenths:Int?){check(handle!=0L){"RTL-SDR închis"};val rc=nativeGain(handle,tenths?:Int.MIN_VALUE);check(rc>=0){"RTL-SDR: câștigul nu a fost acceptat ($rc)"}}
    @Synchronized override fun close(){val old=handle;handle=0;try{if(old!=0L)nativeClose(old)}finally{connection.close();held.close()}}
    companion object{
        val available:Boolean by lazy{runCatching{System.loadLibrary("usb1.0");System.loadLibrary("radio_rtl")}.isSuccess}
        fun matches(d:UsbDevice)=SdrCatalog.isRtl(d.vendorId,d.productId)
        fun open(manager:UsbManager,d:UsbDevice,center:Long,rate:Int,gain:Int?,ppm:Int,direct:Int?):RtlNativeRx{
            require(available){"Driverul nativ lipsește din această versiune"}
            require(matches(d)&&manager.hasPermission(d)){"RTL-SDR: dispozitiv sau permisiune USB invalidă"}
            require(center in 500000L..2200000000L&&rate in listOf(250000,1024000,2048000,2400000)){"RTL-SDR: frecvență / rată invalidă"}
            val held=DeviceUse.take(d,"receptorul SDR");val c=try{manager.openDevice(d)?:error("Nu pot deschide RTL-SDR USB")}catch(e:Exception){held.close();throw e}
            val rx=RtlNativeRx(c,held)
            try{rx.handle=rx.nativeOpen(c.fileDescriptor,center,rate,gain?:Int.MIN_VALUE,ppm,direct?:0);check(rx.handle!=0L){"Driverul nu a deschis tunerul"};rx.description=rx.nativeInfo(rx.handle);return rx}
            catch(e:Exception){rx.close();throw e}
        }
    }
}
