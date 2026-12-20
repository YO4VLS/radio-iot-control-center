package ro.radioiot.control

import kotlin.math.*

enum class RxMode { SPECTRUM, NFM, WFM, AM, USB, LSB }

/** Windowed-sinc complex FIR at rate-changing stages. Coefficients unity DC gain. */
private fun lowpass(taps:Int, cutoff:Double, rate:Double):DoubleArray {
    val h=DoubleArray(taps);val mid=(taps-1)/2.0;val f=cutoff/rate
    for(i in h.indices){val x=i-mid;h[i]=(if(x==0.0)2*f else sin(2*PI*f*x)/(PI*x))*(.54-.46*cos(2*PI*i/(taps-1)))}
    val sum=h.sum();return DoubleArray(taps){h[it]/sum}
}

/** Streaming analog receiver. Input: unsigned interleaved I/Q, output: 48kHz PCM mono.
 * RF centre = requested channel, no frequency offset. State survives input chunks.
 * Amateur-grade experimental DSP, not a calibrated measurement receiver.
 */
class SdrDemodulator(val inputRate:Int,val mode:RxMode) {
    companion object { const val AUDIO_RATE=48000 }
    init { require(inputRate>=250000 && mode!=RxMode.SPECTRUM) }
    private val decimation=max(1,inputRate/(if(mode==RxMode.WFM)250000 else 48000))
    private val midRate=inputRate.toDouble()/decimation
    private val h=lowpass(8*decimation+1,if(mode==RxMode.WFM) min(100000.0,midRate*.40) else midRate*.35,inputRate.toDouble())
    private val ri=DoubleArray(h.size);private val rq=DoubleArray(h.size);private var head=0;private var count=0
    private val channelCut=when(mode){RxMode.WFM->100000.0;RxMode.NFM->8000.0;RxMode.AM->5000.0;else->1400.0}
    private val ch=lowpass(if(mode==RxMode.USB||mode==RxMode.LSB)161 else 65,min(channelCut,midRate*.44),midRate)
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
        require(bytes.size%2==0)
        val out=ShortArray(ceil(bytes.size/2.0*AUDIO_RATE/inputRate).toInt()+3);var n=0
        val threshold=10.0.pow(squelchDb/10.0)
        for(i in bytes.indices step 2){
            ri[head]=((bytes[i].toInt() and 255)-127.5)/127.5
            rq[head]=((bytes[i+1].toInt() and 255)-127.5)/127.5
            head=(head+1)%h.size
            if(++count<decimation)continue
            count=0;var a=0.0;var b=0.0;var pos=if(head==0)h.lastIndex else head-1
            for(k in h.indices){a+=h[k]*ri[pos];b+=h[k]*rq[pos];if(--pos<0)pos=h.lastIndex}
            ci[chHead]=a;cq[chHead]=b;chHead=(chHead+1)%ch.size
            a=0.0;b=0.0;pos=if(chHead==0)ch.lastIndex else chHead-1
            for(k in ch.indices){
                val xr=ci[pos];val xi=cq[pos];a+=chRe[k]*xr-chIm[k]*xi;b+=chRe[k]*xi+chIm[k]*xr
                if(--pos<0)pos=ch.lastIndex
            }
            signalPower+=powerAlpha*(a*a+b*b-signalPower)
            val signal=sqrt(max(signalPower,1e-12))
            var audio=when(mode){
                RxMode.NFM,RxMode.WFM-> {
                    val delta=atan2(b*prevI-a*prevQ,a*prevI+b*prevQ)
                    prevI=a;prevQ=b;delta*midRate/(2*PI*(if(mode==RxMode.WFM)75000.0 else 5000.0))
                }
                RxMode.AM->sqrt(a*a+b*b)/max(0.06,signal)
                RxMode.USB,RxMode.LSB->{gainEnv+=powerAlpha*(abs(a)-gainEnv);a/max(.05,gainEnv*2)}
                else->0.0
            }
            dc+=dcAlpha*(audio-dc);audio-=dc
            if(mode==RxMode.WFM){deemphasis+=deAlpha*(audio-deemphasis);audio=deemphasis}
            lp1+=lpAlpha*(audio-lp1);lp2+=lpAlpha*(lp1-lp2)
            audio=lp2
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
