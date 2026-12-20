package ro.radioiot.control
import android.hardware.usb.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.Closeable

/** Binary USB Host transport for ESP ROM / KISS. No DTR/RTS changes. */
class UsbBinaryPort private constructor(private val conn:UsbDeviceConnection,private val input:UsbEndpoint,private val output:UsbEndpoint,private val ftdi:Boolean):Closeable{
    fun write(data:ByteArray){
        var pos=0
        while(pos<data.size){val n=conn.bulkTransfer(output,data,pos,minOf(4096,data.size-pos),1500);check(n>0){"USB write timeout"};pos+=n}
    }
    fun read(timeout:Int=200):ByteArray{
        val b=ByteArray(if(ftdi)input.maxPacketSize else 4096);val n=conn.bulkTransfer(input,b,b.size,timeout)
        return if(n<=if(ftdi)2 else 0)byteArrayOf() else b.copyOfRange(if(ftdi)2 else 0,n)
    }
    override fun close(){conn.close()}
    companion object{
        fun open(manager:UsbManager,d:UsbDevice,baud:Int):UsbBinaryPort{
            val all=(0 until d.interfaceCount).map{d.getInterface(it)}
            val data=all.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}?:all.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_VENDOR_SPEC&&d.vendorId in listOf(0x10c4,0x0403)}
                ?:error("USB: CDC ACM, CP210x sau FTDI FT232 (experimental)")
            val ctrl=all.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_COMM}
            val eps=(0 until data.endpointCount).map{data.getEndpoint(it)}
            val input=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_IN}?:error("Endpoint IN absent")
            val output=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_OUT}?:error("Endpoint OUT absent")
            val c=manager.openDevice(d)?:error("Permisiune USB absentă")
            try{
                require(c.claimInterface(data,true))
                if(ctrl!=null){
                    if(ctrl.id!=data.id)require(c.claimInterface(ctrl,true))
                    val b=ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN).putInt(baud).put(0).put(0).put(8).array()
                    require(c.controlTransfer(0x21,0x20,0,ctrl.id,b,b.size,1000)==7)
                }else if(d.vendorId==0x10c4){
                    require(c.controlTransfer(0x41,0,1,data.id,null,0,1000)>=0)
                    val b=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(baud).array()
                    require(c.controlTransfer(0x41,0x1e,0,data.id,b,4,1000)==4)
                    require(c.controlTransfer(0x41,3,0x0800,data.id,null,0,1000)>=0)
                }else if(d.vendorId==0x0403){
                    require(d.productId==0x6001){"Doar FT232R PID 6001"}
                    require(baud==115200||baud==9600){"FT232R: 115200 sau 9600"}
                    val ix=data.id+1;val divisor=if(baud==115200)26 else 0x4138
                    require(c.controlTransfer(0x40,0,0,ix,null,0,1000)>=0)
                    require(c.controlTransfer(0x40,3,divisor,ix,null,0,1000)>=0)
                    require(c.controlTransfer(0x40,4,8,ix,null,0,1000)>=0)
                }
                return UsbBinaryPort(c,input,output,d.vendorId==0x0403&&ctrl==null)
            }catch(e:Exception){c.close();throw e}
        }
    }
}
