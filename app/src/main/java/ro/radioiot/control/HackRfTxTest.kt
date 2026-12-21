package ro.radioiot.control

import android.hardware.usb.*
import android.os.Build
import kotlin.math.*

/** Narrow, explicitly armed, one-shot bench test only. No voice TX, no background TX.
 * 50-ohm dummy load required; RF amplifier and bias off. Hardware validation pending.
 */
object HackRfTxTest{
    const val RATE=8000000
    const val MAX_SAMPLES=RATE/2 // 0.5 s of generated baseband, not a hardware power watchdog
    fun frequencyOk(hz:Long)=hz in 144100000L..145900000L||hz in 430100000L..439900000L
    fun iqBlock():ByteArray{
        // A 10 kHz offset carrier, with low IQ amplitude. 800-sample period.
        return ByteArray(1600*20){i->val a=2*PI*(i/2%800)/800
            ((if(i%2==0)cos(a) else sin(a))*12).roundToInt().toByte()
        }
    }
    fun transmit(manager:UsbManager,d:UsbDevice,hz:Long,active:()->Boolean,progress:(Int)->Unit){
        require(frequencyOk(hz)&&HackRfRx.matches(d)&&manager.hasPermission(d)){"Selectează frecvența autorizată și un HackRF USB"}
        val f=(0 until d.interfaceCount).map{d.getInterface(it)}.firstOrNull{iface->(0 until iface.endpointCount).any{iface.getEndpoint(it).address==0x02&&iface.getEndpoint(it).type==UsbConstants.USB_ENDPOINT_XFER_BULK}}?:error("Endpoint TX HackRF absent")
        val ep=(0 until f.endpointCount).map{f.getEndpoint(it)}.first{it.address==0x02}
        val c=manager.openDevice(d)?:error("USB indisponibil")
        var claimed=false
        fun out(req:Int,v:Int=0,i:Int=0,bytes:ByteArray?=null){val n=bytes?.size?:0;check(c.controlTransfer(0x40,req,v,i,bytes,n,700)==n){"HackRF TX: control $req"}}
        try{
            check(c.claimInterface(f,false)){"HackRF ocupat; oprește RX înainte"};claimed=true
            out(1,0);out(17,0);out(23,0)
            out(6,bytes=HackRfRx.le(RATE,1));val filter=1750000;out(7,filter and 65535,filter ushr 16)
            val lo=hz-10000;out(16,bytes=HackRfRx.le((lo/1000000).toInt(),(lo%1000000).toInt()))
            val gain=ByteArray(1);check(c.controlTransfer(0xc0,21,0,0,gain,1,700)==1&&gain[0].toInt()!=0){"TX VGA 0 dB nu a fost confirmat"}
            check(active()){"Test anulat"}
            val samples=iqBlock();val bytesLimit=MAX_SAMPLES*2;var done=0
            val deadline=System.nanoTime()+1_500_000_000L
            out(1,2)
            while(done<bytesLimit&&active()&&System.nanoTime()<deadline){
                val n=minOf(bytesLimit-done,samples.size,if(Build.VERSION.SDK_INT>=28)64000 else 16000)
                val sent=c.bulkTransfer(ep,samples,n,250);check(sent==n){"Transfer TX incomplet; test oprit"};done+=sent;progress(done*100/bytesLimit)
            }
        }finally{
            var idleError:Throwable?=null
            if(claimed){idleError=runCatching{out(1,0)}.exceptionOrNull();runCatching{out(17,0)};runCatching{out(23,0)};runCatching{c.releaseInterface(f)}}
            c.close();if(idleError!=null)error("Comanda IDLE neconfirmată. Oprește și deconectează HackRF.")
        }
    }
}
