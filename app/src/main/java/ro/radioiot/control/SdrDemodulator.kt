package ro.radioiot.control

import kotlin.math.*

enum class RxMode { SPECTRUM, NFM, WFM, AM, USB, LSB, NFM_DATA }

/** Windowed-sinc complex FIR at rate-changing stages. Coefficients unity DC gain. */
private fun lowpass(taps:Int, cutoff:Double, rate:Double):DoubleArray {
    val h=DoubleArray(taps);val mid=(taps-1)/2.0;val f=cutoff/rate
    for(i in h.indices){val x=i-mid;h[i]=(if(x==0.0)2*f else sin(2*PI*f*x)/(PI*x))*(.54-.46*cos(2*PI*i/(taps-1)))}
    val sum=h.sum();return DoubleArray(taps){h[it]/sum}
}

/** Streaming analog receiver. Input: unsigned interleaved I/Q, output: 48kHz PCM mono.
 * Channel offset is mixed before decimation. State survives input chunks.
 * Amateur-grade experimental DSP, not a calibrated measurement receiver.
 */
class SdrDemodulator(val inputRate:Int,val mode:RxMode, val offsetHz:Double=0.0, private val rds:RdsDecoder?=null, private val ais:AisDecoder?=null, stereo:Boolean=false, width:IntRange?=null) {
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
    // A narrow single sideband filter needs steeper edges; the length is fixed at the start, so that a later change keeps the samples.
    private val taps=if(sideband)(if(width==null)161 else 321) else 65
    private var chRe=DoubleArray(0);private var chIm=DoubleArray(0)
    /** Edges of the channel filter, relative to the tuned frequency. */
    private fun build(edges:IntRange?){
        val cut=if(edges!=null)(edges.last-edges.first)/2.0 else when(mode){RxMode.WFM->100000.0;RxMode.NFM,RxMode.NFM_DATA->8000.0;RxMode.AM->5000.0;else->1400.0}
        val center=if(!sideband)0.0 else if(edges!=null)(edges.first+edges.last)/2.0 else if(mode==RxMode.USB)1650.0 else -1650.0
        val ch=lowpass(taps,min(cut,midRate*.44),midRate)
        chRe=DoubleArray(taps){ch[it]*cos(2*PI*center*(it-(taps-1)/2.0)/midRate)}
        chIm=DoubleArray(taps){ch[it]*sin(2*PI*center*(it-(taps-1)/2.0)/midRate)}
        val audio=if(mode==RxMode.WFM)15000.0 else if(mode==RxMode.AM)max(4500.0,cut*.9) else if(sideband&&edges!=null)max(3200.0,cut*2) else 3200.0
        lpAlpha=1-exp(-2*PI*audio/midRate)
    }
    private var lpAlpha=0.0
    init{build(width)}
    /** Another filter on the way, without a break in the sound. */
    fun width(edges:IntRange){build(edges)}
    private val pilot=if(stereo&&mode==RxMode.WFM&&midRate>=120000)StereoPilot(midRate) else null
    private val output=if(pilot!=null)StereoOutput(midRate) else null
    private var sideDc=0.0;private var sideDe=0.0
    /** (L−R)/2 for the samples just returned, which are (L+R)/2; null without stereo. */
    var side:ShortArray?=null;private set
    /** The pilot is received well enough for stereo. */
    val hasStereo get()=pilot?.locked==true
    /** Pilot against its noise in dB and the share of the difference in use. */
    internal val pilotState get()=pilot?.let{it.quality to it.blend}
    // Every sample is kept twice, so that the filter always reads one uninterrupted piece.
    private val ci=DoubleArray(taps*2);private val cq=DoubleArray(taps*2);private var chHead=0
    private var prevI=0.0;private var prevQ=0.0;private var previousAudio=0.0;private var dc=0.0
    private var lp1=0.0;private var lp2=0.0;private var deemphasis=0.0;private var clock=0.0
    private var signalPower=0.0;private var gainEnv=0.01
    var powerDbfs:Float=-120f;private set
    private val dcAlpha=1-exp(-2*PI*35/midRate)
    private val powerAlpha=1-exp(-1/(.045*midRate))
    private val deAlpha=1-exp(-1/(50e-6*midRate))
    fun process(bytes:ByteArray, volume:Float=.6f, squelchDb:Float=-100f):ShortArray {
        require(bytes.size%2==0) { "Bloc IQ cu lungime impară: ${bytes.size}" }
        val out=ShortArray(ceil(bytes.size/2.0*AUDIO_RATE/inputRate).toInt()+4);var n=0;val other=if(output!=null)ShortArray(out.size) else null
        val threshold=if(squelchDb<=-100f)0.0 else 10.0.pow(squelchDb/10.0)
        // This loop runs millions of times a second: the state lives in local variables and returns to the fields at the end.
        var i1=i1;var i2=i2;var i3=i3;var q1=q1;var q2=q2;var q3=q3
        var phase=phase;var count=count;val phaseStep=phaseStep;val decimation=decimation;val mixed=phaseStep!=0||offsetHz!=0.0
        val cosTable=cosTable;val sinTable=sinTable;val ci=ci;val cq=cq;val chRe=chRe;val chIm=chIm;val taps=taps
        for(i in bytes.indices step 2){
            val xr=((bytes[i].toInt() and 255)*2-255)
            val xq=((bytes[i+1].toInt() and 255)*2-255)
            val vi:Long;val vq:Long
            if(!mixed){vi=(xr*128).toLong();vq=(xq*128).toLong()}
            else{val index=phase ushr 20;val cr=cosTable[index];val si=sinTable[index];phase+=phaseStep
                vi=((xr*cr-xq*si) shr 1).toLong();vq=((xr*si+xq*cr) shr 1).toLong()}
            i1+=vi;i2+=i1;i3+=i2;q1+=vq;q2+=q1;q3+=q2
            if(++count<decimation)continue
            count=0
            val di1=i3-iz1;iz1=i3;val di2=di1-iz2;iz2=di1;val di3=di2-iz3;iz3=di2
            val dq1=q3-qz1;qz1=q3;val dq2=dq1-qz2;qz2=dq1;val dq3=dq2-qz3;qz3=dq2
            var a=di3/norm;var b=dq3/norm
            ci[chHead]=a;cq[chHead]=b;ci[chHead+taps]=a;cq[chHead+taps]=b
            a=0.0;b=0.0;var pos=chHead+taps;if(++chHead==taps)chHead=0
            if(sideband)for(k in 0 until taps){val xr=ci[pos];val xi=cq[pos];val cr=chRe[k];val si=chIm[k];pos--;a+=cr*xr-si*xi;b+=cr*xi+si*xr}
            else for(k in 0 until taps){val cr=chRe[k];a+=cr*ci[pos];b+=cr*cq[pos];pos--}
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
            if(output!=null&&pilot!=null){
                val s=pilot.feed(audio);dc+=dcAlpha*(audio-dc);deemphasis+=deAlpha*(audio-dc-deemphasis);sideDc+=dcAlpha*(s-sideDc);sideDe+=deAlpha*(s-sideDc-sideDe)
                val open=signalPower>=threshold
                if(output.feed(if(open)deemphasis else 0.0,if(open)sideDe else 0.0)&&n<out.size){val v=volume.coerceIn(0f,1f)
                    other!![n]=((output.right*v).coerceIn(-1.0,1.0)*32767).roundToInt().toShort();out[n++]=((output.left*v).coerceIn(-1.0,1.0)*32767).roundToInt().toShort()}
                continue
            }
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
        this.i1=i1;this.i2=i2;this.i3=i3;this.q1=q1;this.q2=q2;this.q3=q3;this.phase=phase;this.count=count
        powerDbfs=(10*log10(max(signalPower,1e-12))).toFloat()
        side=other?.copyOf(n)
        return out.copyOf(n)
    }
}
