package ro.radioiot.control
import android.hardware.usb.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.Closeable
import kotlin.math.roundToInt

/** Binary USB Host transport for ESP ROM / KISS. Opening does not change DTR/RTS; only [lines] does, used after a warning for ESP boards. */
class UsbBinaryPort private constructor(private val conn:UsbDeviceConnection,private val input:UsbEndpoint,private val output:UsbEndpoint,private val ftdi:Boolean,private val held:DeviceUse.Hold,private val control:(Boolean,Boolean)->Boolean):Closeable{
    /** Sets DTR and RTS. On a radio cable these can key the transmitter: call only for a development board, after the owner agreed. */
    fun lines(dtr:Boolean,rts:Boolean){check(control(dtr,rts)){"Adaptorul nu acceptă comanda de repornire"}}
    fun write(data:ByteArray){
        var pos=0
        while(pos<data.size){val n=conn.bulkTransfer(output,data,pos,minOf(4096,data.size-pos),1500);check(n>0){"USB write timeout"};pos+=n}
    }
    fun read(timeout:Int=200):ByteArray{
        val b=ByteArray(if(ftdi)input.maxPacketSize else 4096);val n=conn.bulkTransfer(input,b,b.size,timeout)
        return if(n<=if(ftdi)2 else 0)byteArrayOf() else b.copyOfRange(if(ftdi)2 else 0,n)
    }
    override fun close(){conn.close();held.close()}
    companion object{
        fun supported(d:UsbDevice)=d.vendorId in listOf(0x10c4,0x0403,0x1a86)||(0 until d.interfaceCount).any{d.getInterface(it).interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}
        /** Some stations have two serial ports on one cable. */
        fun ports(d:UsbDevice)=(0 until d.interfaceCount).count{d.getInterface(it).interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}.coerceAtLeast(1)
        fun open(manager:UsbManager,d:UsbDevice,baud:Int,stopBits:Int=1,user:String="portul serial USB",port:Int=0):UsbBinaryPort{
            require(baud in 1200..2000000&&stopBits in 1..2)
            val all=(0 until d.interfaceCount).map{d.getInterface(it)}
            val data=all.filter{it.interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}.let{it.getOrNull(port)?:it.firstOrNull()}?:all.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_VENDOR_SPEC&&d.vendorId in listOf(0x10c4,0x0403,0x1a86)}
                ?:error("USB: CDC ACM, CP210x, FT232R sau CH340 (experimental)")
            val ctrl=all.filter{it.interfaceClass==UsbConstants.USB_CLASS_COMM}.let{it.getOrNull(port)?:it.firstOrNull()}
            val eps=(0 until data.endpointCount).map{data.getEndpoint(it)}
            val input=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_IN}?:error("Endpoint IN absent")
            val output=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_OUT}?:error("Endpoint OUT absent")
            val held=DeviceUse.take(d,user);val c=try{manager.openDevice(d)?:error("Permisiune USB absentă")}catch(e:Exception){held.close();throw e}
            try{
                require(c.claimInterface(data,true))
                if(ctrl!=null){
                    if(ctrl.id!=data.id)require(c.claimInterface(ctrl,true))
                    val b=ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN).putInt(baud).put(if(stopBits==2)2 else 0).put(0).put(8).array()
                    require(c.controlTransfer(0x21,0x20,0,ctrl.id,b,b.size,1000)==7)
                }else if(d.vendorId==0x10c4){
                    require(c.controlTransfer(0x41,0,1,data.id,null,0,1000)>=0)
                    val b=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(baud).array()
                    require(c.controlTransfer(0x41,0x1e,0,data.id,b,4,1000)==4)
                    require(c.controlTransfer(0x41,3,0x0800 or (if(stopBits==2)2 else 0),data.id,null,0,1000)>=0)
                }else if(d.vendorId==0x0403){
                    require(d.productId==0x6001){"Doar FT232R PID 6001"}
                    require(baud in listOf(4800,9600,19200,38400,57600,115200)){"FT232R: 4800, 9600, 19200, 38400, 57600, 115200"}
                    val ix=data.id+1;val divisor=SerialDivisor.ftdi(baud)
                    require(c.controlTransfer(0x40,0,0,ix,null,0,1000)>=0)
                    require(c.controlTransfer(0x40,3,divisor and 0xffff,divisor ushr 16,null,0,1000)>=0)
                    require(c.controlTransfer(0x40,4,8 or (if(stopBits==2)0x1000 else 0),ix,null,0,1000)>=0)
                }else if(d.vendorId==0x1a86){
                    require(d.productId in listOf(0x7523,0x5523)){"Doar CH340/CH341 USB UART 7523/5523"}
                    fun out(cmd:Int,v:Int,i:Int){check(c.controlTransfer(0x40,cmd,v,i,null,0,1000)>=0){"CH340 control $cmd"}}
                    fun read(cmd:Int,v:Int){val b=ByteArray(2);check(c.controlTransfer(0xc0,cmd,v,0,b,2,1000)==2){"CH340 detectare $cmd"}}
                    fun speed(){val (v,i)=SerialDivisor.ch340(baud);out(0x9a,0x1312,v);out(0x9a,0x0f2c,i)}
                    read(0x5f,0);out(0xa1,0,0);speed();read(0x95,0x2518)
                    out(0x9a,0x2518,0xc3 or if(stopBits==2)4 else 0)
                    read(0x95,0x0706);out(0xa1,0x501f,0xd90a);speed()
                    out(0x9a,0x2518,0xc3 or if(stopBits==2)4 else 0)
                    // Explicitly deassert RTS/DTR; never assert them (some CAT cables wire RTS to PTT).
                    out(0xa4,0xffff,0);read(0x95,0x0706)
                }else error("Driver serial necunoscut")
                val lines={dtr:Boolean,rts:Boolean->val bits=(if(dtr)1 else 0) or if(rts)2 else 0
                    if(ctrl!=null)c.controlTransfer(0x21,0x22,bits,ctrl.id,null,0,1000)>=0
                    else when(d.vendorId){0x10c4->c.controlTransfer(0x41,7,0x0300 or bits,data.id,null,0,1000)>=0
                        0x0403->c.controlTransfer(0x40,1,0x0300 or bits,data.id+1,null,0,1000)>=0
                        0x1a86->c.controlTransfer(0x40,0xa4,((if(dtr)0x20 else 0) or if(rts)0x40 else 0).inv() and 0xffff,0,null,0,1000)>=0
                        else->false}}
                return UsbBinaryPort(c,input,output,d.vendorId==0x0403&&ctrl==null,held,lines)
            }catch(e:Exception){c.close();held.close();throw e}
        }
    }
}

/** FTDI AN232B-05 and CH340 register divisor protocol. */
object SerialDivisor{
    fun ftdi(baud:Int):Int{
        val divisor=(24000000.0/baud).roundToInt()
        require(divisor in 16..131071)
        val fraction=intArrayOf(0,3,2,4,1,5,6,7)[divisor and 7]
        return (divisor ushr 3) or (fraction shl 14)
    }
    fun ch340(baud:Int):Pair<Int,Int>{
        require(baud in 1200..2000000)
        var factor=1532620800L/baud;var div=3
        while(factor>0xfff0&&div>0){factor=factor shr 3;div--}
        require(factor<=0xfff0)
        val n=(0x10000-factor).toInt()
        return ((n and 0xff00) or div or 0x80) to (n and 0xff)
    }
}
