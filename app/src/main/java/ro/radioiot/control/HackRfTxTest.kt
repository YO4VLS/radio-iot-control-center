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
        // Low-amplitude carrier 10 kHz above the LO, FM modulated with 1 kHz at 2.5 kHz deviation:
        // an NFM receiver hears a tone. Both periods fit in 8000 samples, so repeated blocks are continuous.
        val block=ByteArray(16000)
        for(n in 0 until 8000){
            val a=2*PI*n*10000/RATE+2.5*sin(2*PI*n*1000/RATE)
            block[2*n]=(cos(a)*12).roundToInt().toByte();block[2*n+1]=(sin(a)*12).roundToInt().toByte()
        }
        return ByteArray(64000){block[it%16000]}
    }
    fun transmit(manager:UsbManager,d:UsbDevice,hz:Long,ppm:Double=0.0,active:()->Boolean,progress:(Int)->Unit):Int{
        require(frequencyOk(hz)&&HackRfRx.matches(d)&&manager.hasPermission(d)){"Selectează frecvența autorizată și un HackRF USB"}
        val f=(0 until d.interfaceCount).map{d.getInterface(it)}.firstOrNull{iface->(0 until iface.endpointCount).any{iface.getEndpoint(it).address==0x02&&iface.getEndpoint(it).type==UsbConstants.USB_ENDPOINT_XFER_BULK}}?:error("Endpoint TX HackRF absent")
        val ep=(0 until f.endpointCount).map{f.getEndpoint(it)}.first{it.address==0x02}
        val held=DeviceUse.take(d,"emisia cu HackRF");val c=try{manager.openDevice(d)?:error("USB indisponibil")}catch(e:Exception){held.close();throw e}
        var claimed=false
        fun out(req:Int,v:Int=0,i:Int=0,bytes:ByteArray?=null){val n=bytes?.size?:0;check(c.controlTransfer(0x40,req,v,i,bytes,n,700)==n){"HackRF TX: control $req"}}
        try{
            check(c.claimInterface(f,false)){"HackRF ocupat; oprește RX înainte"};claimed=true
            out(1,0);out(17,0);out(23,0)
            out(6,bytes=HackRfRx.le(RATE,1));val filter=1750000;out(7,filter and 65535,filter ushr 16)
            val lo=FreqCorrection.command(hz-10000,ppm);out(16,bytes=HackRfRx.le((lo/1000000).toInt(),(lo%1000000).toInt()))
            val gain=ByteArray(1);check(c.controlTransfer(0xc0,21,0,0,gain,1,700)==1&&gain[0].toInt()!=0){"TX VGA 0 dB nu a fost confirmat"}
            check(active()){"Test anulat"}
            val samples=iqBlock();val bytesLimit=MAX_SAMPLES*2;var done=0
            val deadline=System.nanoTime()+1_500_000_000L
            out(1,2)
            while(done<bytesLimit&&active()&&System.nanoTime()<deadline){
                val n=minOf(bytesLimit-done,samples.size,if(Build.VERSION.SDK_INT>=28)64000 else 16000)
                val sent=c.bulkTransfer(ep,samples,n,250);check(sent==n){"Transfer TX incomplet ($sent din $n octeți); test oprit"};done+=sent;progress(done*100/bytesLimit)
            }
            return done/2
        }finally{
            var idleError:Throwable?=null
            if(claimed){idleError=runCatching{out(1,0)}.exceptionOrNull();runCatching{out(17,0)};runCatching{out(23,0)};runCatching{c.releaseInterface(f)}}
            c.close();held.close();if(idleError!=null)error("Comanda IDLE neconfirmată. Oprește și deconectează HackRF.")
        }
    }
}
