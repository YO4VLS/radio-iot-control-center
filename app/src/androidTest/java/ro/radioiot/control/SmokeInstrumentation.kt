package ro.radioiot.control

import android.app.Activity
import android.app.Instrumentation
import android.net.nsd.NsdServiceInfo
import android.util.ArrayMap
import java.util.Collections
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** No radio, credentials or hardware are needed: every module must open offline. */
class SmokeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }
    private fun find(view:View,predicate:(View)->Boolean):View? {
        if(predicate(view))return view
        if(view is ViewGroup)for(i in 0 until view.childCount) {
            find(view.getChildAt(i),predicate)?.let{return it}
        }
        return null
    }
    private fun testMdnsTxt() {
        // Mirrors the unmodifiable ArrayMap returned by NsdServiceInfo on Android.
        val entries = ArrayMap<String, ByteArray?>()
        repeat(15) { entries["a$it"] = ("v$it").toByteArray(Charsets.UTF_8) }
        val bounded = formatMdnsTxt(Collections.unmodifiableMap(entries))
        check(bounded.split(" • ").size == 12) { "Expected 12 bounded TXT items: $bounded" }
        check(bounded.split(" • ").all { it.matches(Regex("a[0-9]+=v[0-9]+")) })
        check(formatMdnsTxt(emptyMap()).isEmpty())
        check(formatMdnsTxt(linkedMapOf("flag" to null, "model" to "test".toByteArray())) == "flag • model=test")
        check(formatMdnsTxt(mapOf("long" to ByteArray(150) { 65 })).substringAfter('=').length == 100)
        // Exercise Android's actual NSD TXT map, not only the mock representation.
        val service = NsdServiceInfo()
        service.setAttribute("model", "Test")
        service.setAttribute("vendor", "RadioIoT")
        val actual = formatMdnsTxt(service.attributes)
        check(actual.contains("model=Test") && actual.contains("vendor=RadioIoT")) { "Actual NSD TXT map failed" }
    }
    override fun onStart() {
        var activity:Activity?=null
        val report=Bundle()
        try {
            testMdnsTxt()
            val intent=Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val a=startActivitySync(intent);activity=a
            val modules=listOf("APRS","SDR","RF Analyzer","Consolă TCP","Rețea","Home Assistant","MQTT","AI / IoT",
                "Echipamente","USB diagnostic","USB Serial","Firmware","Diagnostice","Plan dezvoltare")
            fun viewRoot()=a.window.decorView
            fun assertHealthy(){
                check(find(viewRoot()){it is TextView && (it.text.toString()=="Modul indisponibil" || it.text.toString().startsWith("Radio & IoT • recuperare"))}==null){"Module or startup fallback rendered"}
            }
            fun click(tag:String) {
                runOnMainSync {
                    val v=find(viewRoot()){it.tag==tag}?:error("Missing navigation: $tag")
                    check(v.performClick()){"Unable to click $tag"}
                    assertHealthy()
                }
                waitForIdleSync()
            }
            runOnMainSync {
                assertHealthy()
                check(find(viewRoot()){it is TextView && it.text.toString()=="Panou de control"}!=null){"Launch dashboard missing"}
            }
            for(m in modules) {
                click("module:$m")
                click("nav:Acasă")
            }
            // Navigation through the compact category pages (wide layouts open modules directly).
            if(a.resources.configuration.screenWidthDp<760){
                click("nav:group:Radio");click("module:APRS");click("nav:Acasă")
                click("nav:group:Rețea");click("module:Rețea");click("nav:Acasă")
                click("nav:group:IoT");click("module:Home Assistant");click("nav:Acasă")
                click("nav:group:Instrumente");click("module:USB diagnostic");click("nav:Acasă")
            }
            report.putString("stream","\nPASS: mDNS TXT iteration (ArrayMap and actual NSD attributes)\nPASS: dashboard and all 14 offline modules; width ${a.resources.configuration.screenWidthDp}dp\n")
            finish(Activity.RESULT_OK,report)
        } catch(t:Throwable) {
            report.putString("stream","\nFAIL: ${t.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED,report)
        } finally {
            activity?.let{a->runCatching{runOnMainSync{a.finish()}}}
        }
    }
}
