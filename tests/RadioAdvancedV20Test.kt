package ro.radioiot.control
import kotlin.math.*
fun main(){
    check(DmrSlotDecoder.encode(128)==0x803da)
    for(v in 0..255){val c=DmrSlotDecoder.encode(v);check(DmrSlotDecoder.decode(c)?.value==v)
        check(DmrSlotDecoder.decode(c xor 0x80021)?.value==v)}
    for(a in 0..254)for(b in a+1..255)check(Integer.bitCount(DmrSlotDecoder.encode(a) xor DmrSlotDecoder.encode(b))>=7)
    // Build a standard group call LC (destination TG 226, source ID 2261234)
    val raw=byteArrayOf(0,0,0,0,0,226.toByte(),0x22,0x80.toByte(),0xf2.toByte())
    fun mul(a:Int,b:Int):Int{var x=a;var y=b;var p=0;while(y>0){if(y and 1!=0)p=p xor x;y=y ushr 1;x=x shl 1;if(x>=256)x=x xor 0x11d};return p}
    val poly=IntArray(12){if(it<9)raw[it].toInt() and 255 else 0}
    for(i in 0..8){val v=poly[i];poly[i+1]=poly[i+1] xor mul(v,0x0e);poly[i+2]=poly[i+2] xor mul(v,0x38);poly[i+3]=poly[i+3] xor mul(v,0x40)}
    val lc=raw+ByteArray(3){(poly[9+it] xor 0x96).toByte()}
    val decoded=DmrLinkControl.parse(lc,1)!!
    check(decoded.destinationId==226&&decoded.sourceId==0x2280f2&&decoded.group)
    val invalid=lc.copyOf();invalid[6]=(invalid[6].toInt() xor 1).toByte();check(DmrLinkControl.parse(invalid,1)==null)
    val bits=BooleanArray(196);var at=0
    for(r in 0..8)for(c in (if(r==0)3 else 0)..10){bits[1+r*15+c]=(lc[at/8].toInt() and (1 shl (7-at%8)))!=0;at++}
    val rowParity=intArrayOf(9,13,15,14,7,10,5,11,12,6,3)
    val colParity=intArrayOf(15,14,7,10,5,11,12,6,3)
    for(r in 0..8){var parity=0;for(c in 0..10)if(bits[1+r*15+c])parity=parity xor rowParity[c];for(c in 0..3)bits[1+r*15+11+c]=parity and (1 shl (3-c))!=0}
    for(c in 0..14){var parity=0;for(r in 0..8)if(bits[1+r*15+c])parity=parity xor colParity[r];for(r in 0..3)bits[1+(r+9)*15+c]=parity and (1 shl (3-r))!=0}
    val encoded=BooleanArray(196);for(i in 0..195)encoded[i*181%196]=bits[i]
    check(DmrLinkControl.bptc(encoded)!!.contentEquals(lc))
    encoded[77]=!encoded[77];check(DmrLinkControl.bptc(encoded)!!.contentEquals(lc))
    val slot=DmrSlotDecoder.encode(0x71)
    val symbols=ArrayList<Int>()
    fun appendBits(a:BooleanArray){for(i in a.indices step 2)symbols.add((if(a[i])2 else 0)+(if(a[i+1])1 else 0))}
    fun appendWord(v:Long,n:Int){for(i in n-2 downTo 0 step 2)symbols.add((v shr i and 3L).toInt())}
    appendBits(encoded.copyOfRange(0,98));appendWord((slot shr 10).toLong(),10);appendWord(0xDFF57D75DF5DL,48);appendWord((slot and 1023).toLong(),10);appendBits(encoded.copyOfRange(98,196))
    val wave=ShortArray(3000);val levels=intArrayOf(5000,15000,-5000,-15000)
    for(i in symbols.indices)repeat(10){k->wave[500+i*10+k]=levels[symbols[i]].toShort()}
    val b=DmrSlotDecoder.scan(wave)
    check(b.any{it.color==7&&it.type==1&&it.call==decoded}){"DMR $b"}
    // FM IQ generated from a 4FSK burst at 250 kS/s (not over the air).
    val inputRate=250000;val iq=ByteArray(inputRate/5*2);var fphase=0.0
    for(i in 0 until iq.size/2){
        val k=(i-inputRate/40)*4800/inputRate
        val hz=if(i>=inputRate/40&&k in symbols.indices)intArrayOf(648,1944,-648,-1944)[symbols[k]] else 0
        fphase+=2*PI*hz/inputRate
        iq[2*i]=(128+100*cos(fphase)).roundToInt().toByte()
        iq[2*i+1]=(128+100*sin(fphase)).roundToInt().toByte()
    }
    val rawPcm=SdrDemodulator(inputRate,RxMode.NFM_DATA).process(iq,1f)
    check(DmrSlotDecoder.scan(rawPcm).any{it.call==decoded}){"DMR IQ demod: "+DmrSlotDecoder.scan(rawPcm)}
    check(DmrSlotDecoder.scan(ShortArray(48000)).isEmpty())
    check(DmrSlotDecoder.scan(ShortArray(wave.size){(-wave[it]).toShort()},true).any{it.call==decoded})
    // PCM UTC slot assembly: wait 1 s to next boundary, then exact 15 s.
    val windows=mutableListOf<Pair<Int,Long>>();val f=PcmWindows(720000,0,15000){a,t->windows.add(a.size to t)}
    repeat(16){i->f.feed(ShortArray(48000),15000L+i*1000)}
    check(windows.single()==(720000 to 15000L)){"$windows"}
    // Fax black/white stripes and geometry.
    val fax=ShortArray(48000);var phase=0.0
    for(i in fax.indices){phase+=2*PI*(if(i%24000<12000)1500 else 2300)/48000;fax[i]=(sin(phase)*15000).toInt().toShort()}
    val img=WeatherFax.decode(fax)
    check(img.rows==2&&img.width==1810)
    check((img.pixels[img.width/4] and 255)<25&&(img.pixels[img.width*3/4] and 255)>230)
    // Scottie S1 and Robot72 exact timing from mode reference.
    val signal=ArrayList<Short>();var pos=0.0;phase=0.0
    fun tone(hz:Double,ms:Double){pos+=ms*48;while(signal.size<pos.roundToInt()){signal.add((sin(phase)*15000).toInt().toShort());phase+=2*PI*hz/48000}}
    fun header(vis:Int){signal.clear();pos=0.0;phase=0.0;tone(1900.0,300.0);tone(1200.0,10.0);tone(1900.0,300.0);tone(1200.0,30.0);repeat(7){tone(if(vis shr it and 1==1)1100.0 else 1300.0,30.0)};tone(if(Integer.bitCount(vis)%2==1)1100.0 else 1300.0,30.0);tone(1200.0,30.0)}
    header(60);tone(1200.0,9.0)
    repeat(4){tone(1500.0,1.5);tone(1500.0,138.240);tone(1500.0,1.5);tone(1500.0,138.240);tone(1200.0,9.0);tone(1500.0,1.5);tone(2300.0,138.240)}
    val sc=SstvRx.decode(signal.toShortArray(),48000,null)
    check(sc.mode.vis==60&&sc.rows>=3)
    val px=sc.pixels[480];check((px shr 16 and 255)>200&&(px and 255)<30)
    header(12);repeat(5){tone(1200.0,9.0);tone(1500.0,3.0);tone(1900.0,138.0);tone(1500.0,4.5);tone(1900.0,1.5);tone(1900.0,69.0);tone(2300.0,4.5);tone(1500.0,1.5);tone(1900.0,69.0)}
    val rob=SstvRx.decode(signal.toShortArray(),48000,null)
    check(rob.mode.vis==12&&rob.rows>=4)
    val gray=rob.pixels[480];check((gray and 255) in 100..150&&(gray shr 16 and 255) in 100..150)
    check(!SmartBeacon.due(30_000,20.0,90.0,0.0,10));check(SmartBeacon.due(61_000,20.0,90.0,0.0,10));check(!SmartBeacon.due(61_000,20.0,359.0,1.0,10))
    val wx=AprsWx.parse(AprsPacket("TEST1","APRS",emptyList(),"!4427.00N/02833.00E_090/010g020t068r010p020h50b10132"))!!
    check(abs(wx.temperatureC!!-20)<.001&&wx.humidity==50.0&&wx.pressureHpa==1013.2&&abs(wx.rainHourMm!!-2.54)<.001)
    check(AprsWx.telemetry("T#001,123,002,003,004,255,10101010")!=null)
    check(AprsWx.telemetry("T#001,999,002,003,004,255,10101010")==null)
    println("DMR Golay/BPTC/RS/LC/TG ID, polarity, UTC slot, WEFAX, Scottie/Robot72, APRS WX/SmartBeaconing: OK")
}
