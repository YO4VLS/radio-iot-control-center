package ro.radioiot.control

import kotlin.math.*

/** The receiver as it was in v0.71, kept only to prove that the faster one gives exactly the same sound. */
private fun lowpassV71(taps:Int, cutoff:Double, rate:Double):DoubleArray {
    val h=DoubleArray(taps);val mid=(taps-1)/2.0;val f=cutoff/rate
    for(i in h.indices){val x=i-mid;h[i]=(if(x==0.0)2*f else sin(2*PI*f*x)/(PI*x))*(.54-.46*cos(2*PI*i/(taps-1)))}
    val sum=h.sum();return DoubleArray(taps){h[it]/sum}
}

/** Streaming analog receiver. Input: unsigned interleaved I/Q, output: 48kHz PCM mono.
 * Channel offset is mixed before decimation. State survives input chunks.
 * Amateur-grade experimental DSP, not a calibrated measurement receiver.
 */
internal class SdrDemodulatorV71(val inputRate:Int,val mode:RxMode, val offsetHz:Double=0.0, private val rds:RdsDecoder?=null, private val ais:AisDecoder?=null) {
    companion object { const val AUDIO_RATE=48000 }
    init { require(inputRate in 250000..20000000 && mode!=RxMode.SPECTRUM && offsetHz.isFinite() && abs(offsetHz)<inputRate/2.0) { "Demodulator invalid: rată $inputRate, mod $mode, decalaj ${offsetHz} Hz" } }
    private val decimation=max(1,inputRate/(if(mode==RxMode.WFM)320000 else 48000))
    private val midRate=inputRate.toDouble()/decimation
    // Three-stage CIC: O(1) work per RF sample, then channel FIR at audio/IF rate.
    // Long arithmetic wraps modulo 2^64; the comb differences cancel integrator wrap.
    private var i1=0L;private var i2=0L;private var i3=0L
    private var q1=0L;private var q2=0L;private var q3=0L
    private var iz1=0L;private var iz2=0L;private var iz3=0L
    private var qz1=0L;private var qz2=0L;private var qz3=0L
    private var count=0
    private val norm=32767.0*decimation.toDouble()*decimation*decimation
    private var phaseStep=(offsetHz/inputRate*4294967296.0).roundToLong().toInt()
    /** Moves the tuning without a restart; phase stays continuous, so digital frames survive Doppler correction. */
    fun shift(extraHz:Double){val f=offsetHz+extraHz;if(f.isFinite()&&abs(f)<inputRate/2.0)phaseStep=(f/inputRate*4294967296.0).roundToLong().toInt()}
    private var phase=0
    private val cosTable=IntArray(4096){(cos(2*PI*it/4096)*256).roundToInt()}
    private val sinTable=IntArray(4096){(-sin(2*PI*it/4096)*256).roundToInt()}
    private val sideband=mode==RxMode.USB||mode==RxMode.LSB
    private val channelCut=when(mode){RxMode.WFM->100000.0;RxMode.NFM,RxMode.NFM_DATA->8000.0;RxMode.AM->5000.0;else->1400.0}
    private val ch=lowpassV71(if(mode==RxMode.USB||mode==RxMode.LSB)161 else 65,min(channelCut,midRate*.44),midRate)
    private val center=when(mode){RxMode.USB->1650.0;RxMode.LSB->-1650.0;else->0.0}
    private val chRe=DoubleArray(ch.size){ch[it]*cos(2*PI*center*(it-(ch.size-1)/2.0)/midRate)}
    private val chIm=DoubleArray(ch.size){ch[it]*sin(2*PI*center*(it-(ch.size-1)/2.0)/midRate)}
    private val ci=DoubleArray(ch.size);private val cq=DoubleArray(ch.size);private var chHead=0
    private var prevI=0.0;private var prevQ=0.0;private var previousAudio=0.0;private var dc=0.0
    private var lp1=0.0;private var lp2=0.0;private var deemphasis=0.0;private var clock=0.0
    private var signalPower=0.0;private var gainEnv=0.01
    var powerDbfs:Float=-120f;private set
    private val audioCut=if(mode==RxMode.WFM)15000.0 else if(mode==RxMode.AM)4500.0 else 3200.0
    private val lpAlpha=1-exp(-2*PI*audioCut/midRate)
    private val dcAlpha=1-exp(-2*PI*35/midRate)
    private val powerAlpha=1-exp(-1/(.045*midRate))
    private val deAlpha=1-exp(-1/(50e-6*midRate))
    fun process(bytes:ByteArray, volume:Float=.6f, squelchDb:Float=-100f):ShortArray {
        require(bytes.size%2==0) { "Bloc IQ cu lungime impară: ${bytes.size}" }
        val out=ShortArray(ceil(bytes.size/2.0*AUDIO_RATE/inputRate).toInt()+4);var n=0
        val threshold=if(squelchDb<=-100f)0.0 else 10.0.pow(squelchDb/10.0)
        for(i in bytes.indices step 2){
            val xr=((bytes[i].toInt() and 255)*2-255)
            val xq=((bytes[i+1].toInt() and 255)*2-255)
            val vi:Long;val vq:Long
            if(phaseStep==0&&offsetHz==0.0){vi=(xr*128).toLong();vq=(xq*128).toLong()}
            else{val index=phase ushr 20;val cr=cosTable[index];val si=sinTable[index];phase+=phaseStep
                vi=((xr*cr-xq*si) shr 1).toLong();vq=((xr*si+xq*cr) shr 1).toLong()}
            i1+=vi;i2+=i1;i3+=i2;q1+=vq;q2+=q1;q3+=q2
            if(++count<decimation)continue
            count=0
            val di1=i3-iz1;iz1=i3;val di2=di1-iz2;iz2=di1;val di3=di2-iz3;iz3=di2
            val dq1=q3-qz1;qz1=q3;val dq2=dq1-qz2;qz2=dq1;val dq3=dq2-qz3;qz3=dq2
            var a=di3/norm;var b=dq3/norm
            ci[chHead]=a;cq[chHead]=b;chHead=(chHead+1)%ch.size
            a=0.0;b=0.0;var pos=if(chHead==0)ch.lastIndex else chHead-1
            for(k in ch.indices){
                val xr=ci[pos];val xi=cq[pos];val cr=chRe[k];if(sideband){a+=cr*xr-chIm[k]*xi;b+=cr*xi+chIm[k]*xr}else{a+=cr*xr;b+=cr*xi}
                if(--pos<0)pos=ch.lastIndex
            }
            signalPower+=powerAlpha*(a*a+b*b-signalPower)
            val signal=sqrt(max(signalPower,1e-12))
            var audio=when(mode){
                RxMode.NFM,RxMode.NFM_DATA,RxMode.WFM-> {
                    val delta=atan2(b*prevI-a*prevQ,a*prevI+b*prevQ)
                    prevI=a;prevQ=b;delta*midRate/(2*PI*(if(mode==RxMode.WFM)75000.0 else 5000.0))
                }
                RxMode.AM->sqrt(a*a+b*b)/max(0.06,signal)
                RxMode.USB,RxMode.LSB->{gainEnv+=powerAlpha*(abs(a)-gainEnv);a/max(.05,gainEnv*2)}
                else->0.0
            }
            if(mode==RxMode.WFM)rds?.feed(audio,midRate)
            if(mode==RxMode.NFM)ais?.feed(audio,midRate)
            if(mode!=RxMode.NFM_DATA){dc+=dcAlpha*(audio-dc);audio-=dc}
            if(mode==RxMode.WFM){deemphasis+=deAlpha*(audio-deemphasis);audio=deemphasis}
            lp1+=lpAlpha*(audio-lp1);lp2+=lpAlpha*(lp1-lp2)
            if(mode!=RxMode.NFM_DATA)audio=lp2
            if(signalPower<threshold)audio=0.0
            // Linear interpolation onto 48 kHz; midRate >= audio rate for configured rates.
            val old=clock;clock+=AUDIO_RATE
            if(clock>=midRate){val fraction=((midRate-old)/AUDIO_RATE).coerceIn(0.0,1.0);clock-=midRate
                val y=(previousAudio+(audio-previousAudio)*fraction)*volume.coerceIn(0f,1f)
                if(n<out.size)out[n++]=(y.coerceIn(-1.0,1.0)*32767).roundToInt().toShort()
            }
            previousAudio=audio
        }
        powerDbfs=(10*log10(max(signalPower,1e-12))).toFloat()
        return out.copyOf(n)
    }
}

fun main() {
        val rnd = java.util.Random(3)
        for (rate in listOf(250_000, 1_024_000, 2_048_000, 8_000_000)) for (mode in RxMode.entries) { if (mode == RxMode.SPECTRUM) continue
            for (offset in listOf(0.0, 61_234.0, -40_000.0)) { val a = SdrDemodulator(rate, mode, offset); val b = SdrDemodulatorV71(rate, mode, offset); var ph = 0.0
                // Uneven blocks and a change of tuning on the way, as in the application.
                for ((n, size) in listOf(8192, 2, 6, 16384, 30_000, 131_072, 1000, 65_536).withIndex()) { val iq = ByteArray(size)
                    for (i in 0 until size / 2) { ph += 2 * PI * (offset + 3000 * sin(i / 900.0)) / rate; iq[2 * i] = (128 + 70 * cos(ph) + 9 * rnd.nextGaussian()).toInt().coerceIn(0, 255).toByte(); iq[2 * i + 1] = (128 + 70 * sin(ph) + 9 * rnd.nextGaussian()).toInt().coerceIn(0, 255).toByte() }
                    if (n == 4) { a.shift(1250.0); b.shift(1250.0) }
                    val level = if (n == 6) -20f else -100f
                    check(a.process(iq, .8f, level).contentEquals(b.process(iq, .8f, level)) && a.powerDbfs == b.powerDbfs) { "$mode $rate $offset block $n" } } } }
        println("PASS: the faster receiver gives the same samples")
    }
