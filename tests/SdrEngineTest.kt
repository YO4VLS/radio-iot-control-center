package ro.radioiot.control

import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.math.*

fun main() {
    val fft = SdrFft(1024)
    for (bin in listOf(-183,112,0)) {
        val samples=ByteArray(2048)
        for(i in 0 until 1024){
            val phase=2*PI*i*bin/1024
            samples[2*i]=(127.5+127.5*.5*cos(phase)).roundToInt().toByte()
            samples[2*i+1]=(127.5+127.5*.5*sin(phase)).roundToInt().toByte()
        }
        val s=fft.spectrum(samples)
        val peak=s.indices.maxByOrNull{s[it]}!!
        check(peak==512+bin){"Wrong FFT peak: $peak, bin $bin"}
        check(abs(s[peak]+6.0206)<0.15){"Wrong amplitude ${s[peak]}"}
    }
    val server=ServerSocket(0)
    var commands=emptyList<Pair<Int,Long>>()
    var failure:Throwable?=null
    val job=thread {
        try {
            server.accept().use { s ->
                s.soTimeout=5000
                val out=s.getOutputStream()
                out.write("RTL0".toByteArray()+ByteArray(8));out.flush()
                val input=DataInputStream(s.getInputStream())
                commands=(1..3).map{input.readUnsignedByte() to (input.readInt().toLong() and 0xffffffffL)}
                out.write(ByteArray(2048){(it%256).toByte()});out.flush()
            }
        } catch(t:Throwable){failure=t}
    }
    Socket().use { s ->
        val input=RtlTcp.connect(s,"127.0.0.1",server.localPort,439075000L,1024000)
        val received=ByteArray(2048);input.readFully(received)
        check(received.contentEquals(ByteArray(2048){(it%256).toByte()}))
    }
    job.join(6000);server.close();check(!job.isAlive);check(failure==null)
    check(commands==listOf(2 to 1024000L,1 to 439075000L,3 to 0L)){"Wrong commands: $commands"}
    println("PASS: FFT positive, negative and DC tones; amplitude normalization; RTL0 TCP header, commands and IQ byte transport.")
}
