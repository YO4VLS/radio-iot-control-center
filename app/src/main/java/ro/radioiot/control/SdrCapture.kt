package ro.radioiot.control
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Bounded session capture; stopped before using the Android document picker. */
class SdrCapture(val iq:Boolean,val centerHz:Long,val rate:Int){
    val maxBytes=if(iq)32*1024*1024 else 60*48000*2
    private val out=ByteArrayOutputStream();@Volatile var stopped=false;private set
    @Synchronized fun iq(bytes:ByteArray){if(!iq||stopped)return;val n=minOf(bytes.size,(maxBytes-out.size()).coerceAtLeast(0));out.write(bytes,0,n);if(out.size()>=maxBytes)stopped=true}
    @Synchronized fun pcm(samples:ShortArray){if(iq||stopped)return;for(v in samples){if(out.size()+2>maxBytes){stopped=true;break};out.write(v.toInt() and 255);out.write((v.toInt() ushr 8) and 255)}}
    @Synchronized fun size()=out.size()
    @Synchronized fun stop(){stopped=true}
    @Synchronized fun write(target:OutputStream){stop();if(!iq)target.write(wavHeader(out.size()));out.writeTo(target)}
    fun name()=if(iq)"radio_${centerHz}Hz_${rate}sps_u8.iq" else "radio_audio_48k.wav"
    companion object{fun wavHeader(size:Int):ByteArray{require(size>=0&&size%2==0);return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36+size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array()}}
}

/** DTMF detector from PCM: 40 ms Goertzel windows, dominant row/column and two consecutive windows. */
class DtmfDecoder(private val emit:(String)->Unit){
    private val freqs=intArrayOf(697,770,852,941,1209,1336,1477,1633)
    private val map=arrayOf("123A","456B","789C","*0#D")
    private val window=ShortArray(1920);private var pos=0;private var candidate=' ';private var count=0;private var held=' '
    fun feed(pcm:ShortArray){for(v in pcm){window[pos++]=v;if(pos==window.size){pos=0;decode()}}}
    private fun decode(){
        val powers=freqs.map{f->val c=2*cos(2*PI*f/48000);var a=0.0;var b=0.0;for(x in window){val q=x+c*a-b;b=a;a=q};a*a+b*b-c*a*b}
        var e=0.0;for(v in window)e+=v.toDouble()*v
        val row=(0..3).maxByOrNull{powers[it]}!!;val col=(4..7).maxByOrNull{powers[it]}!!
        val r2=(0..3).filter{it!=row}.maxOf{powers[it]};val c2=(4..7).filter{it!=col}.maxOf{powers[it]}
        val ch=if(e/window.size>10000&&powers[row]>r2*5&&powers[col]>c2*5&&powers[row]+powers[col]>e*window.size*.25&&powers[row]>powers[col]/8&&powers[col]>powers[row]/8)map[row][col-4]else ' '
        if(ch==candidate)count++ else{candidate=ch;count=1}
        if(count>=2&&ch!=held){held=ch;if(ch!=' ')emit("DTMF: $ch")}
    }
}
