package ro.radioiot.control
import android.app.Activity
import android.widget.*
import android.view.View
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
class PanelUi(private val a:Activity){
    val muted=Color.rgb(158,175,190);val accent=Color.rgb(101,223,196);val fg=Color.rgb(233,241,247)
    fun dp(n:Int)=(n*a.resources.displayMetrics.density+.5f).toInt()
    fun text(s:String,size:Float=15f,bold:Boolean=false)=TextView(a).apply{text=s;textSize=size;setTextColor(if(bold)fg else muted);if(bold)setTypeface(null,Typeface.BOLD)}
    fun col()=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    fun put(p:LinearLayout,v:View,gap:Int=8){p.addView(v,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(gap)})}
    fun button(s:String,action:()->Unit)=Button(a).apply{text=s;isAllCaps=false;setTextColor(accent);setOnClickListener{action()}}
    fun card(p:LinearLayout,title:String):LinearLayout{
        val c=col().apply{background=GradientDrawable().apply{setColor(Color.rgb(27,37,48));cornerRadius=dp(12).toFloat()};setPadding(dp(13),dp(13),dp(13),dp(9))}
        put(c,text(title,18f,true));put(p,c,12);return c
    }
}
