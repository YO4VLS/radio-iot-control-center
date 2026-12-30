package ro.radioiot.control

import android.hardware.usb.*
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.io.Closeable

object MassStorageBot {
    fun cbw(tag:Int,cmd:ByteArray,length:Int,read:Boolean):ByteArray{
        require(cmd.size in 1..16&&length>=0)
        return ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN).putInt(0x43425355).putInt(tag).putInt(length)
            .put(if(read)0x80.toByte()else 0).put(0).put(cmd.size.toByte()).put(cmd).array()
    }
    fun validateCsw(b:ByteArray,tag:Int){require(b.size==13);val p=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);require(p.int==0x53425355&&p.int==tag&&p.int==0&&p.get().toInt()==0){"SCSI: stare, tag sau transfer incorect"}}
    fun rw(op:Int,lba:Long,blocks:Int):ByteArray{require(op in listOf(0x28,0x2a)&&lba in 0..0xffffffffL&&blocks in 1..65535);return ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN).put(op.toByte()).put(0).putInt(lba.toInt()).put(0).putShort(blocks.toShort()).put(0).array()}
    fun hex(b:ByteArray)=b.joinToString(""){"%02x".format(it.toInt() and 255)}
    fun readExact(input:InputStream,b:ByteArray,n:Int){var p=0;while(p<n){val k=input.read(b,p,n-p);check(k>0){"Imagine întreruptă"};p+=k}}
    data class Image(val bytes:Long,val sha:String)
    fun inspect(input:InputStream,active:()->Boolean,progress:(Long)->Unit):Image{
        val digest=MessageDigest.getInstance("SHA-256");val block=ByteArray(131072);val first=ByteArray(512);readExact(input,first,512)
        require(first[510]==0x55.toByte()&&first[511]==0xaa.toByte()){"Imagine fără semnătură MBR 55AA (numai IMG de disc brut)"};digest.update(first);var size=512L
        while(true){check(active()){"Anulat"};val n=input.read(block);if(n<0)break;if(n==0)continue;size+=n;require(size<=128L*1024*1024*1024){"Imagine prea mare (maxim 128 GiB)"};digest.update(block,0,n);progress(size)}
        require(size%512==0L){"Imagine nealiniată la sectoare"};return Image(size,hex(digest.digest()))
    }
}
/** SCSI direct-access removable, one LUN, BOT only. The caller has checked that Android uses no removable volume; its idle kernel driver is detached here and comes back at close. */
class UsbSdWriter private constructor(private val conn:UsbDeviceConnection,private val iface:UsbInterface,private val epIn:UsbEndpoint,private val epOut:UsbEndpoint,private val held:DeviceUse.Hold):Closeable{
    data class Medium(val name:String,val block:Int,val blocks:Long){val bytes get()=blocks*block}
    private var seq=1;@Volatile private var closed=false
    private fun transfer(ep:UsbEndpoint,bytes:ByteArray){var off=0;while(off<bytes.size){check(!closed){"USB închis"};val n=conn.bulkTransfer(ep,bytes,off,minOf(bytes.size-off,16384),5000);check(n>0){"USB BOT transfer eșuat"};off+=n}}
    private fun command(cdb:ByteArray,n:Int=0,out:ByteArray?=null):ByteArray{
        check(out==null||out.size==n);val tag=seq++;val cbw=MassStorageBot.cbw(tag,cdb,n,out==null&&n>0)
        check(conn.bulkTransfer(epOut,cbw,cbw.size,5000)==31){"CBW incomplet"}
        val data=out?:ByteArray(n);if(n>0)transfer(if(out==null)epIn else epOut,data)
        val csw=ByteArray(13);check(conn.bulkTransfer(epIn,csw,csw.size,10000)==13){"CSW absent"};MassStorageBot.validateCsw(csw,tag);return data
    }
    fun medium():Medium{
        val inquiry=command(byteArrayOf(0x12,0,0,0,36,0),36)
        require((inquiry[0].toInt() and 31)==0&&(inquiry[1].toInt() and 128)!=0){"Numai disc direct-access marcat removable"}
        val cap=ByteBuffer.wrap(command(byteArrayOf(0x25,0,0,0,0,0,0,0,0,0),8)).order(ByteOrder.BIG_ENDIAN)
        val last=cap.int.toLong() and 0xffffffffL;val block=cap.int;require(last!=0xffffffffL&&block in listOf(512,4096)){"Capacitate/bloc incompatibile cu SCSI READ CAPACITY(10)"}
        return Medium(String(inquiry,8,28,Charsets.US_ASCII).trim(),block,last+1)
    }
    fun writeAndVerify(input:InputStream,img:MassStorageBot.Image,medium:Medium,active:()->Boolean,progress:(String,Long,Long)->Unit){
        require(medium()==medium){"Mediu schimbat"};require(img.bytes<=medium.bytes&&img.bytes%medium.block==0L){"Imagine prea mare sau nealiniată"}
        val count=img.bytes/medium.block;var lba=0L;val sha=MessageDigest.getInstance("SHA-256");val batch=(32768/medium.block)
        while(lba<count){check(active()){"Anulat; card incomplet"};val n=minOf(batch.toLong(),count-lba).toInt();val data=ByteArray(n*medium.block);MassStorageBot.readExact(input,data,data.size);sha.update(data);command(MassStorageBot.rw(0x2a,lba,n),data.size,data);lba+=n;progress("Scriere",lba*medium.block,img.bytes)}
        require(input.read()==-1&&MassStorageBot.hex(sha.digest())==img.sha){"Fișierul sursă s-a modificat!"}
        command(byteArrayOf(0x35,0,0,0,0,0,0,0,0,0));lba=0;val verify=MessageDigest.getInstance("SHA-256")
        while(lba<count){check(active()){"Verificare anulată"};val n=minOf(batch.toLong(),count-lba).toInt();val data=command(MassStorageBot.rw(0x28,lba,n),n*medium.block);verify.update(data);lba+=n;progress("Verificare",lba*medium.block,img.bytes)}
        require(MassStorageBot.hex(verify.digest())==img.sha){"Verificare SHA-256 eșuată; nu folosi cardul"}
    }
    override fun close(){if(closed)return;closed=true;runCatching{conn.releaseInterface(iface)};conn.close();held.close()}
    companion object{
        fun candidates(d:UsbDevice)=(0 until d.interfaceCount).map{d.getInterface(it)}.filter{it.interfaceClass==8&&it.interfaceSubclass==6&&it.interfaceProtocol==0x50}
        fun open(manager:UsbManager,d:UsbDevice):UsbSdWriter{
            val f=candidates(d).singleOrNull()?:error("Necesită exact o interfață USB Mass Storage SCSI BOT (nu UASP)")
            val eps=(0 until f.endpointCount).map{f.getEndpoint(it)}.filter{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK}
            val input=eps.singleOrNull{it.direction==UsbConstants.USB_DIR_IN}?:error("Bulk IN absent");val output=eps.singleOrNull{it.direction==UsbConstants.USB_DIR_OUT}?:error("Bulk OUT absent")
            val held=DeviceUse.take(d,"scrierea imaginii pe card");val c=try{manager.openDevice(d)?:error("Permisiune USB absentă")}catch(e:Exception){held.close();throw e}
            try{check(c.claimInterface(f,true)){"Unitate ocupată de altă aplicație"};val lun=ByteArray(1);val r=c.controlTransfer(0xa1,0xfe,0,f.id,lun,1,1000);require(r<0||r==1&&lun[0].toInt()==0){"Numai un singur LUN"};return UsbSdWriter(c,f,input,output,held)}catch(e:Exception){c.close();held.close();throw e}
        }
    }
}
