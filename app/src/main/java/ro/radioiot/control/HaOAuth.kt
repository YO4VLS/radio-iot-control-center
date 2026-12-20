package ro.radioiot.control

import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/** HA IndieAuth + OAuth authorization code with S256 PKCE. Secrets are process-only. */
object HaOAuth {
    const val CLIENT_ID="https://raw.githubusercontent.com/YO4VLS/radio-iot-control-center/v0.12-radio-tools/oauth-client.html"
    data class Pending(val slot:Int,val base:String,val redirect:String,val state:String,val verifier:String,val created:Long)
    data class Session(val base:String,val access:String,val refresh:String,val expiresAt:Long)
    fun origin(s:String):String {
        val u=URL(s.trim().trimEnd('/'))
        require(u.protocol in listOf("http","https") && u.host.isNotBlank() && u.userInfo==null && u.query==null && u.ref==null && u.path.isEmpty()){"Adresa trebuie să fie originea HTTP(S), fără cale sau credențiale"}
        return u.toString()
    }
    private fun b64(b:ByteArray)=Base64.encodeToString(b,Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun random()=b64(ByteArray(32).apply{SecureRandom().nextBytes(this)})
    fun pending(slot:Int,base:String,scheme:String)=Pending(slot,origin(base),"$scheme://ha-auth",random(),random(),System.currentTimeMillis())
    fun authorize(p:Pending):Uri=Uri.parse(p.base+"/auth/authorize").buildUpon()
        .appendQueryParameter("client_id",CLIENT_ID).appendQueryParameter("redirect_uri",p.redirect)
        .appendQueryParameter("state",p.state).appendQueryParameter("code_challenge",b64(MessageDigest.getInstance("SHA-256").digest(p.verifier.toByteArray(Charsets.US_ASCII))))
        .appendQueryParameter("code_challenge_method","S256").build()
    fun callback(p:Pending,uri:Uri):String {
        val expected=Uri.parse(p.redirect)
        require(uri.scheme==expected.scheme&&uri.host==expected.host&&uri.path.orEmpty().isEmpty()&&uri.fragment==null){"Callback OAuth invalid"}
        require(System.currentTimeMillis()-p.created in 0..600000){"Autorizare expirată"}
        require(uri.getQueryParameters("state")==listOf(p.state)){"Stare OAuth invalidă"}
        val codes=uri.getQueryParameters("code")
        require(codes.size==1&&codes[0].isNotBlank()&&codes[0].length<=4096){"Cod de autorizare absent"}
        return codes[0]
    }
    private fun post(base:String,fields:Map<String,String>):JSONObject {
        val c=URL(origin(base)+"/auth/token").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false;c.requestMethod="POST";c.doOutput=true;c.connectTimeout=8000;c.readTimeout=12000
            c.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
            c.setRequestProperty("Accept","application/json")
            val body=fields.entries.joinToString("&"){URLEncoder.encode(it.key,"UTF-8")+"="+URLEncoder.encode(it.value,"UTF-8")}.toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(body.size);c.outputStream.use{it.write(body)}
            val status=c.responseCode;require(status==200){"OAuth HTTP $status"}
            return JSONObject(c.inputStream.bufferedReader().use{it.readText()})
        }finally{c.disconnect()}
    }
    private fun session(base:String,j:JSONObject,refresh:String=""):Session{
        val access=j.getString("access_token");val r=j.optString("refresh_token",refresh);val ttl=j.getLong("expires_in")
        require(access.isNotBlank()&&r.isNotBlank()&&ttl in 1..86400&&j.optString("token_type","Bearer").equals("Bearer",true)){"Răspuns token invalid"}
        return Session(base,access,r,System.currentTimeMillis()+ttl*1000L)
    }
    fun exchange(p:Pending,code:String)=session(p.base,post(p.base,mapOf("grant_type" to "authorization_code","client_id" to CLIENT_ID,"code" to code,"code_verifier" to p.verifier)))
    fun refresh(s:Session)=session(s.base,post(s.base,mapOf("grant_type" to "refresh_token","client_id" to CLIENT_ID,"refresh_token" to s.refresh)),s.refresh)
}
