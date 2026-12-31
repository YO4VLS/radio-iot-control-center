package ro.radioiot.control

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.*

/**
 * Pool of [blocks] reusable IQ buffers, each exactly [blockBytes] long.
 * Do not fill it inside ArrayBlockingQueue.apply: there `size` is the queue's element count (v0.22 regression).
 */
internal fun iqBlockPool(blocks:Int,blockBytes:Int):java.util.concurrent.ArrayBlockingQueue<ByteArray>{
    require(blocks>0&&blockBytes>0&&blockBytes%2==0) { "Rezervor IQ invalid: $blocks blocuri de $blockBytes octeți" }
    val pool=java.util.concurrent.ArrayBlockingQueue<ByteArray>(blocks)
    repeat(blocks){pool.offer(ByteArray(blockBytes))}
    return pool
}

/** FFT of unsigned, interleaved I/Q, normalized to complex amplitude full scale. */
class SdrFft(val size: Int = 1024) {
    init { require(size > 1 && size and (size-1) == 0) { "Dimensiunea FFT trebuie să fie putere a lui 2" } }
    private val window = DoubleArray(size) { .5 - .5 * cos(2 * PI * it / (size - 1)) }
    private val norm = window.sum()
    private val real = DoubleArray(size)
    private val imag = DoubleArray(size)
    fun spectrum(iq: ByteArray, offset: Int = 0): FloatArray =
        FloatArray(size).also { spectrumInto(iq, offset, it) }

    internal fun spectrumInto(iq: ByteArray, offset: Int, result: FloatArray) {
        require(result.size == size)
        require(offset >= 0 && iq.size - offset >= size * 2) { "Buffer IQ prea mic pentru FFT: ${iq.size} octeți, offset $offset, dimensiune $size" }
        for (i in 0 until size) {
            real[i] = (((iq[offset+2*i].toInt() and 255) - 127.5) / 127.5) * window[i]
            imag[i] = (((iq[offset+2*i+1].toInt() and 255) - 127.5) / 127.5) * window[i]
        }
        transform(result)
    }
    /** The same picture for sound; the upper half holds the positive frequencies. */
    internal fun soundInto(pcm: ShortArray, result: FloatArray) {
        require(result.size == size && pcm.size >= size)
        for (i in 0 until size) { real[i] = pcm[i] / 32768.0 * window[i]; imag[i] = 0.0 }
        transform(result)
    }
    private fun transform(result: FloatArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val r=real[i]; real[i]=real[j]; real[j]=r; val q=imag[i];imag[i]=imag[j];imag[j]=q }
        }
        var length=2
        while(length<=size) {
            val a=-2*PI/length; val c=cos(a); val s=sin(a)
            for(start in 0 until size step length) {
                var wr=1.0; var wi=0.0
                for(k in 0 until length/2) {
                    val u=start+k; val v=u+length/2
                    val tr=real[v]*wr-imag[v]*wi; val ti=real[v]*wi+imag[v]*wr
                    real[v]=real[u]-tr;imag[v]=imag[u]-ti;real[u]+=tr;imag[u]+=ti
                    val next=wr*c-wi*s;wi=wr*s+wi*c;wr=next
                }
            }
            length*=2
        }
        for (i in result.indices) {
            val idx=(i+size/2)%size
            result[i] = (20*log10(max(1e-8,hypot(real[idx],imag[idx])/norm))).toFloat()
        }
    }
}

/** Conventional RTL0 protocol: binary command 1 byte + big-endian uint32. */
object RtlTcp {
    /** Commands sent while the samples keep coming. */
    private fun send(socket:Socket,vararg commands:Pair<Int,Long>){val b=java.nio.ByteBuffer.allocate(5*commands.size);for((c,v) in commands){b.put(c.toByte());b.putInt(v.toInt())};socket.getOutputStream().apply{write(b.array());flush()}}
    fun tune(socket:Socket,hz:Long){require(hz in 1..4294967295L){"Frecvență RTL-TCP invalidă: $hz"};send(socket,1 to hz)}
    fun gain(socket:Socket,tenths:Int?){if(tenths==null)send(socket,3 to 0L) else send(socket,3 to 1L,4 to tenths.toLong())}
    fun connect(socket:Socket, host:String, port:Int, frequency:Long, rate:Int, gainTenths:Int?=null, ppm:Int=0, directSampling:Int?=null): DataInputStream {
        require(port in 1..65535 && frequency in 1..4294967295L && rate>0) { "Parametri RTL-TCP invalizi: port $port, frecvență $frequency, rată $rate" }
        NetDelay.connect(socket,"RTL-TCP",host,port,5000)
        socket.soTimeout=5000
        val input=DataInputStream(socket.getInputStream().buffered(65536))
        val header=ByteArray(12); input.readFully(header)
        require(String(header,0,4,Charsets.US_ASCII)=="RTL0") { "Serverul nu a trimis antet RTL0" }
        val out=DataOutputStream(socket.getOutputStream())
        fun send(cmd:Int,value:Long) { out.writeByte(cmd);out.writeInt(value.toInt()) }
        if(directSampling!=null)send(9,directSampling.toLong())
        send(2,rate.toLong());send(1,frequency);send(3,if(gainTenths==null)0 else 1)
        if(gainTenths!=null)send(4,gainTenths.toLong())
        if(ppm!=0)send(5,ppm.toLong())
        out.flush()
        return input
    }
}
