package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.*
import android.widget.*

/** Public web receivers use their operator's own interface, not a guessed IQ protocol.
 * No JavaScript bridge, no file access, and no TLS bypass.
 */
class OnlineRadioPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a)
    private var web:WebView?=null
    private var status:TextView?=null
    private var current=""
    private val prefs=a.getSharedPreferences("radio_iot",0)
    fun close(){web?.let{it.stopLoading();it.onPause();(it.parent as? android.view.ViewGroup)?.removeView(it);it.destroy()};web=null}
    fun render(rolink:Boolean=false,compact:Boolean=false){
        val c=ui.card(root,if(rolink)"RoLink Live" else "SDR Online • receptoare publice")
        status=ui.text(if(rolink)"Sursa oficială • ultimele 10 transmisii" else "Alege catalogul sau adresa unui receptor permis.")
        ui.put(c,status!!)
        val w=WebView(a).apply{
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.mediaPlaybackRequiresUserGesture=true
            settings.setSupportZoom(true)
            settings.builtInZoomControls=true
            settings.displayZoomControls=false
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                    val url=r.url
                    return if(url.scheme in listOf("https","http"))false else true
                }
                override fun onPageFinished(v:WebView,url:String){current=url;status?.text="Pagină încărcată • date furnizate de operator"}
                override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame)status?.text="Eroare pagină: "+e.description}
            }
        }
        web=w
        if(rolink){
            ui.put(c,ui.button("Reîncarcă RoLink"){load("https://admin.rolink-net.ro/status10/")})
            c.addView(w,LinearLayout.LayoutParams(-1,ui.dp(if(compact)260 else 540)))
            load("https://admin.rolink-net.ro/status10/")
        }else{
            val catalogs=listOf("KiwiSDR • listă" to "https://rx.kiwisdr.com/","KiwiSDR • hartă" to "https://map.kiwisdr.com/","WebSDR" to "https://www.websdr.org/","OpenWebRX / Receiverbook" to "https://www.receiverbook.de/")
            catalogs.forEach{(n,u)->ui.put(c,ui.button(n){load(u)})}
            val address=EditText(a).apply{hint="URL receptor public";inputType=android.text.InputType.TYPE_TEXT_VARIATION_URI;setSingleLine(true);setText(prefs.getString("onlineFavorite",""))}
            ui.put(c,address)
            ui.put(c,ui.button("Deschide URL"){load(address.text.toString())})
            ui.put(c,ui.button("Salvează receptor curent ca favorit"){if(valid(current)){prefs.edit().putString("onlineFavorite",current).apply();address.setText(current);status?.text="Favorit salvat"}})
            c.addView(w,LinearLayout.LayoutParams(-1,ui.dp(560)))
            ui.put(c,ui.button("Înapoi în pagină"){if(w.canGoBack())w.goBack()})
        }
        ui.put(c,ui.button("Deschide în browser"){if(valid(current))a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(current)))})
    }
    private fun valid(url:String):Boolean=runCatching{val u=Uri.parse(url);u.scheme in listOf("https","http") && !u.host.isNullOrBlank() && u.userInfo==null}.getOrDefault(false)
    private fun load(url:String){val trimmed=url.trim();if(!valid(trimmed)){status?.text="URL HTTP/HTTPS invalid";return};current=trimmed;status?.text="Se încarcă…";web?.loadUrl(trimmed)}
}
