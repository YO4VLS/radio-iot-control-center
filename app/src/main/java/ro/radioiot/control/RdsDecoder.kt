package ro.radioiot.control

import kotlin.math.*

/** RDS 57 kHz differential biphase decoder. CRC-valid 4-block groups only, no error correction.
 * Multiple sampling phases handle initial timing uncertainty. Strong-signal experimental receiver.
 */
class RdsDecoder(private val emit:(String)->Unit){
    companion object{
        val OFFSETS=intArrayOf(0x0fc,0x198,0x168,0x1b4,0x350)
        fun syndrome(word:Int):Int{
            var v=word
            for(i in 25 downTo 10)if(v and (1 shl i)!=0)v=v xor (0x5b9 shl (i-10))
            return v and 1023
        }
    }
    private var rate=0.0;private var stepR=0.0;private var stepI=0.0;private var oscR=1.0;private var oscI=0.0
    private var a=0.0;private var b=0.0;private var c=0.0;private var d=0.0;private var e=0.0;private var f=0.0
    private var alpha=0.0;private var clock=0.0;private var count=0
    private val ri=DoubleArray(16);private val rq=DoubleArray(16);private var samples=0
    private var firstI=0.0;private var firstQ=0.0;private var lastI=0.0;private var lastQ=0.0
    private val phases=Array(16){Phase()}
    private var pi=-1;private var ps=CharArray(8){' '};private var psMask=0
    private var rt=CharArray(64){' '};private var rtMask=0;private var rtAB=-1;private var rtVersion=-1
    private var last=""
    fun feed(mpx:Double,rate:Double){
        if(this.rate!=rate){this.rate=rate;stepR=cos(2*PI*57000/rate);stepI=-sin(2*PI*57000/rate);alpha=1-exp(-2*PI*2800/rate)}
        if(rate<130000)return
        a+=alpha*(mpx*oscR-a);b+=alpha*(mpx*oscI-b)
        c+=alpha*(a-c);d+=alpha*(b-d)
        e+=alpha*(c-e);f+=alpha*(d-f)
        val next=oscR*stepR-oscI*stepI;oscI=oscI*stepR+oscR*stepI;oscR=next
        if(++count==4096){val m=hypot(oscR,oscI);oscR/=m;oscI/=m;count=0}
        clock+=19000
        if(clock>=rate){clock-=rate;sample(e,f)}
    }
    private fun sample(i:Double,q:Double){
        val idx=samples and 15;val middle=(samples+8) and 15
        firstI+=ri[middle]-ri[idx];firstQ+=rq[middle]-rq[idx]
        lastI+=i-ri[middle];lastQ+=q-rq[middle]
        ri[idx]=i;rq[idx]=q;samples++
        if(samples>=16)phases[idx].symbol(firstI-lastI,firstQ-lastQ)
    }
    private inner class Phase{
        var prevI=0.0;var prevQ=0.0;var seen=false
        val normal=BitSync();val inverted=BitSync()
        fun symbol(i:Double,q:Double){
            if(seen){val bit=if(i*prevI+q*prevQ<0)1 else 0;normal.bit(bit);inverted.bit(bit xor 1)}
            seen=true;prevI=i;prevQ=q
        }
    }
    private inner class BitSync{
        var shift=0;var bits=0;var wait=0;var expected=0
        val words=IntArray(4)
        fun bit(b:Int){
            shift=((shift shl 1) or b) and 0x3ffffff;bits++
            if(bits<26)return
            if(wait>0){wait--;if(wait>0)return}
            val s=syndrome(shift)
            if(expected==0){
                if(s==OFFSETS[0]){words[0]=shift ushr 10;expected=1;wait=26}
            }else{
                val valid=s==OFFSETS[expected]||expected==2&&s==OFFSETS[4]
                if(valid){words[expected]=shift ushr 10;expected++
                    if(expected==4){group(words);expected=0};wait=26
                }else{expected=0;if(s==OFFSETS[0]){words[0]=shift ushr 10;expected=1;wait=26}}
            }
        }
    }
    private fun char(x:Int):Char=if(x==13)'\r' else if(x in 32..126)x.toChar() else ' '
    private fun group(w:IntArray){
        if(pi!=w[0]){pi=w[0];ps=CharArray(8){' '};psMask=0;rt=CharArray(64){' '};rtMask=0;rtAB=-1;rtVersion=-1}
        val type=(w[1] ushr 12) and 15;val version=(w[1] ushr 11) and 1
        if(type==0){val pos=w[1] and 3;ps[pos*2]=char(w[3] ushr 8);ps[pos*2+1]=char(w[3] and 255);psMask=psMask or (1 shl pos)}
        if(type==2){
            val ab=(w[1] ushr 4) and 1
            if(ab!=rtAB||version!=rtVersion){rtAB=ab;rtVersion=version;rt=CharArray(64){' '};rtMask=0}
            val pos=w[1] and 15
            if(version==0){val at=pos*4;rt[at]=char(w[2] ushr 8);rt[at+1]=char(w[2] and 255);rt[at+2]=char(w[3] ushr 8);rt[at+3]=char(w[3] and 255)}
            else{rt[pos*2]=char(w[3] ushr 8);rt[pos*2+1]=char(w[3] and 255)}
            rtMask=rtMask or (1 shl pos)
        }
        var segments=0;while(segments<16&&rtMask and (1 shl segments)!=0)segments++
        val name=if(psMask==15)String(ps).trim()else ""
        val radioText=String(rt,0,segments*(if(rtVersion==1)2 else 4)).substringBefore('\r').trim()
        val message="RDS PI %04X".format(pi)+(if(name.isNotEmpty())" • $name" else "")+(if(radioText.isNotEmpty())"\n$radioText" else "")
        if(message!=last){last=message;emit(message)}
    }
}
