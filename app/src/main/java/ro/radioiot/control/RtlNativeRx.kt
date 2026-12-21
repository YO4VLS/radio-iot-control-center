package ro.radioiot.control

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import java.io.InputStream

/** Native RTL bridge: opens only an Android permission-granted FD.
 * The bundled driver is optional for Apache-only builds. Reader thread owns open/read/close.
 */
class RtlNativeRx private constructor(private val connection:UsbDeviceConnection):InputStream(){
    private var handle=0L
    var description="RTL-SDR USB";private set
    private external fun nativeOpen(fd:Int,hz:Long,rate:Int,gain:Int,ppm:Int,direct:Int):Long
    private external fun nativeRead(handle:Long,data:ByteArray,off:Int,len:Int):Int
    private external fun nativeInfo(handle:Long):String
    private external fun nativeClose(handle:Long)
    override fun read():Int{val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255}
    @Synchronized override fun read(b:ByteArray,off:Int,len:Int):Int{
        if(len==0)return 0
        require(off>=0&&len>=0&&off<=b.size-len)
        if(handle==0L)return -1
        return nativeRead(handle,b,off,minOf(len,131072))
    }
    @Synchronized override fun close(){val old=handle;handle=0;try{if(old!=0L)nativeClose(old)}finally{connection.close()}}
    companion object{
        val available:Boolean by lazy{runCatching{System.loadLibrary("usb1.0");System.loadLibrary("radio_rtl")}.isSuccess}
        fun matches(d:UsbDevice)=d.vendorId==0x0bda&&d.productId in listOf(0x2832,0x2838)
        fun open(manager:UsbManager,d:UsbDevice,center:Long,rate:Int,gain:Int?,ppm:Int,direct:Int?):RtlNativeRx{
            require(available){"Driverul nativ lipsește din această versiune"}
            require(matches(d)&&manager.hasPermission(d)){"RTL-SDR: dispozitiv sau permisiune USB invalidă"}
            require(center in 500000L..1766000000L&&rate in listOf(250000,1024000,2048000,2400000)){"RTL-SDR: frecvență / rată invalidă"}
            val c=manager.openDevice(d)?:error("Nu pot deschide RTL-SDR USB")
            val rx=RtlNativeRx(c)
            try{rx.handle=rx.nativeOpen(c.fileDescriptor,center,rate,gain?:Int.MIN_VALUE,ppm,direct?:0);check(rx.handle!=0L){"Driverul nu a deschis tunerul"};rx.description=rx.nativeInfo(rx.handle);return rx}
            catch(e:Exception){rx.close();throw e}
        }
    }
}
