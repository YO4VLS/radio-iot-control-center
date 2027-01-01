package ro.radioiot.propagation.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

/** Host-independent workbench chrome. The owner supplies actions, map, data and lifecycle.
 * No Activity, permission, storage, network or host-singleton dependencies. */
class PlannerWorkspace(context: Context, val palette: Palette = Palette(), title: String = "Propagation Lab",
                       subtitle: String = "Simulator RF independent") : LinearLayout(context) {
    data class Palette(val canvas:Int=0xff07121e.toInt(), val panel:Int=0xff102131.toInt(),
        val border:Int=0xff29445b.toInt(), val accent:Int=0xff42d9ff.toInt(),
        val text:Int=0xffedf6ff.toInt(), val muted:Int=0xffa5bccd.toInt(),
        val input:Int=0xff081724.toInt(), val active:Int=0xff12374b.toInt(), val badge:Int=0xff102d40.toInt(),
        val onAccent:Int=0xff07121e.toInt())
    val controls = column()
    val mapContent = column()
    val results = column()
    val commands = LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
    private val navigation = LinearLayout(context)
    private val body = LinearLayout(context)
    private val leftScroll = pane(controls)
    private val mapScroll = pane(mapContent)
    private val rightScroll = pane(results)
    private val tabs = mutableListOf<Button>()
    private var mode = 0
    private var expanded = false
    private var widthDp = -1
    val isWide get() = widthDp >= 1000
    val selectedPanel get()=mode
    val mapExpanded get()=expanded
    fun px(v:Int) = (v * resources.displayMetrics.density + .5f).toInt()
    fun column() = LinearLayout(context).apply { orientation=VERTICAL }
    private fun pane(view:LinearLayout) = ScrollView(context).apply {
        isFillViewport = false
        clipToPadding=false
        isVerticalScrollBarEnabled=false
        addView(view,LayoutParams(-1,-2))
    }
    fun surface(fill:Int=palette.panel,stroke:Int=palette.border,corner:Int=12) = GradientDrawable().apply {
        setColor(fill); setStroke(px(1),stroke); cornerRadius=px(corner).toFloat()
    }
    /** For labels lying on the map: readable over any tile, in any palette. */
    fun overlay(corner:Int=8) = surface((palette.canvas and 0xffffff) or 0xe6000000.toInt(),palette.border,corner)
    fun text(value:String, size:Float=14f, muted:Boolean=false, bold:Boolean=false) = TextView(context).apply {
        text=value; textSize=size; setTextColor(if(muted) palette.muted else palette.text)
        if(bold) setTypeface(typeface,Typeface.BOLD)
        setPadding(px(4),px(6),px(4),px(6))
    }
    fun sectionLabel(value:String) = text(value,12f,muted=true,bold=true).apply {
        setPadding(px(2),px(8),px(2),px(3))
    }
    fun style(button:Button,active:Boolean=false,compact:Boolean=false) {
        button.setAllCaps(false)
        button.setTextColor(if(active) palette.accent else palette.text)
        button.textSize=if(compact) 12f else 14f
        button.setTypeface(button.typeface,Typeface.BOLD)
        button.minHeight=px(if(compact) 40 else 46)
        button.minimumHeight=px(if(compact) 40 else 46)
        button.minWidth=0
        button.setPadding(px(10),px(6),px(10),px(6))
        button.background=RippleDrawable(ColorStateList.valueOf((palette.text and 0xffffff) or 0x33000000),
            surface(if(active) palette.active else palette.panel, if(active) palette.accent else palette.border,9),null)
    }
    fun button(label:String, active:Boolean=false, action:()->Unit) = Button(context).apply {
        text=label; style(this,active); setOnClickListener { action() }
    }
    fun primary(label:String,action:()->Unit) = button(label,true,action).apply {
        setTextColor(palette.onAccent)
        background=RippleDrawable(ColorStateList.valueOf((palette.onAccent and 0xffffff) or 0x33000000),surface(palette.accent,palette.accent,10),null)
    }
    fun addAction(label:String,action:()->Unit) {
        val b=button(label,false,action)
        style(b,false,true)
        commands.addView(b,LayoutParams(-2,-2).apply { marginEnd=px(6) })
    }
    fun row(vararg views:View) = LinearLayout(context).apply {
        gravity=Gravity.CENTER_VERTICAL
        views.forEachIndexed { index,view -> addView(view,LayoutParams(0,-2,1f).apply {
            if(index<views.lastIndex) marginEnd=px(6)
        }) }
    }
    fun card(parent:LinearLayout,title:String):LinearLayout {
        val box=column().apply { background=surface(); setPadding(px(12),px(8),px(12),px(12)) }
        box.addView(text(title,15f,bold=true).apply {
            setTextColor(palette.accent)
            setPadding(px(2),px(4),px(2),px(10))
        })
        parent.addView(box,LayoutParams(-1,-2).apply { setMargins(px(2),px(5),px(2),px(7)) })
        return box
    }
    fun metric(parent:LinearLayout,label:String,value:String,highlight:Boolean=false) {
        val r=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(0,px(2),0,px(2)) }
        val caption=text(label,12f,muted=true)
        val amount=text(value,14f,bold=true).apply {
            gravity=Gravity.END
            if(highlight) setTextColor(palette.accent)
        }
        r.addView(caption,LayoutParams(0,-2,1.2f))
        r.addView(amount,LayoutParams(0,-2,1f))
        parent.addView(r,LayoutParams(-1,-2))
        parent.addView(View(context).apply { setBackgroundColor(palette.border) },LayoutParams(-1,px(1)))
    }
    fun styleInput(input:EditText) {
        input.setTextColor(palette.text)
        input.setHintTextColor(palette.muted)
        input.textSize=15f
        input.setSingleLine(true)
        input.minimumHeight=px(42)
        input.setPadding(px(10),px(6),px(10),px(6))
        input.background=surface(palette.input,palette.border,8)
    }
    fun styleCheck(input:CheckBox) {
        input.setTextColor(palette.text)
        input.textSize=13f
        input.buttonTintList=ColorStateList.valueOf(palette.accent)
        input.minimumHeight=px(44)
    }
    fun styleSpinner(input:Spinner,labels:List<String>) {
        input.adapter=object:ArrayAdapter<String>(context,android.R.layout.simple_spinner_item,labels) {
            override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                (super.getView(position,convertView,parent) as TextView).apply {
                    setTextColor(palette.text); textSize=14f; setPadding(px(10),px(10),px(10),px(10))
                }
            override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                text(getItem(position).orEmpty(),14f).apply {
                    setBackgroundColor(palette.panel)
                    setPadding(px(12),px(14),px(12),px(14))
                }
        }
        input.background=surface(palette.input,palette.border,8)
        input.setPopupBackgroundDrawable(surface(palette.panel))
        input.minimumHeight=px(42)
    }
    /** The selected inline card is shown without opening another Android window. */
    fun reveal(view:View) {
        show(1)
        leftScroll.post {
            if(!leftScroll.isShown || !view.isShown) return@post
            val rect=android.graphics.Rect()
            view.getDrawingRect(rect)
            leftScroll.offsetDescendantRectToMyCoords(view,rect)
            leftScroll.smoothScrollTo(0,rect.top)
        }
    }
    private fun antennaBadge() = object:View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=palette.accent; strokeWidth=1.8f; style=Paint.Style.STROKE
            strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND
        }
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            canvas.save()
            canvas.scale(width/40f,height/40f)
            canvas.drawCircle(20f,13f,2.4f,paint)
            canvas.drawLine(20f,16f,20f,25f,paint)
            canvas.drawLine(20f,18f,12f,33f,paint)
            canvas.drawLine(20f,18f,28f,33f,paint)
            canvas.drawLine(12f,33f,28f,33f,paint)
            canvas.drawArc(11f,4f,29f,22f,130f,100f,false,paint)
            canvas.drawArc(11f,4f,29f,22f,-50f,100f,false,paint)
            canvas.drawArc(5f,-2f,35f,28f,140f,80f,false,paint)
            canvas.drawArc(5f,-2f,35f,28f,-40f,80f,false,paint)
            canvas.restore()
        }
    }
    init {
        orientation=VERTICAL
        fitsSystemWindows=true
        setBackgroundColor(palette.canvas)
        setPadding(px(10),px(6),px(10),px(8))
        val header=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
        header.addView(antennaBadge().apply { background=surface(palette.badge,palette.border,12) },LayoutParams(px(44),px(44)))
        val titles=column()
        titles.addView(text(title,21f,bold=true).apply { setPadding(0,0,0,0) })
        titles.addView(text(subtitle,11f,muted=true).apply { setPadding(0,0,0,0) })
        header.addView(titles,LayoutParams(0,-2,1f).apply { marginStart=px(10) })
        addView(header,LayoutParams(-1,-2).apply { bottomMargin=px(8) })
        addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled=false
            addView(commands)
        },LayoutParams(-1,-2).apply { bottomMargin=px(6) })
        listOf("Hartă","Parametri","Rezultate").forEachIndexed { index,name ->
            val tab=button(name,index==0) { show(index) }
            tabs.add(tab); navigation.addView(tab,LayoutParams(0,-2,1f).apply { if(index<2) marginEnd=px(6) })
        }
        addView(body,LayoutParams(-1,0,1f))
        addView(navigation,LayoutParams(-1,-2).apply { topMargin=px(6) })
        addOnLayoutChangeListener { _,l,_,r,_,_,_,_,_ ->
            val w=((r-l)/resources.displayMetrics.density).toInt()
            if(w>0 && w!=widthDp) { widthDp=w; updateLayout() }
        }
        updateLayout()
    }
    fun show(index:Int) {
        require(index in 0..2)
        mode=index; expanded=false; updateLayout()
        if(isWide) when(index) { 0 -> mapScroll.smoothScrollTo(0,0); 1 -> leftScroll.smoothScrollTo(0,0); 2 -> rightScroll.smoothScrollTo(0,0) }
    }
    fun toggleMapOnly():Boolean {
        expanded=!expanded; mode=0; updateLayout(); return expanded
    }
    private fun updateLayout() {
        body.removeAllViews()
        if(isWide && !expanded) {
            val side=(widthDp*.24).toInt().coerceIn(250,320)
            body.addView(leftScroll,LayoutParams(px(side),-1).apply { marginEnd=px(8) })
            body.addView(mapScroll,LayoutParams(0,-1,1f))
            body.addView(rightScroll,LayoutParams(px(side),-1).apply { marginStart=px(8) })
        } else {
            body.addView(listOf(mapScroll,leftScroll,rightScroll)[if(expanded) 0 else mode],LayoutParams(-1,-1))
        }
        navigation.visibility=if(isWide && !expanded) GONE else VISIBLE
        tabs.forEachIndexed { i,b -> style(b,i==mode,true) }
    }
}
