package ro.radioiot.control

import android.app.Activity
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.*
import android.print.pdf.PrintedPdfDocument
import java.io.FileOutputStream

/** Native Android print dialog: choose Save as PDF or an installed printer. */
object DiagnosticPrint {
    fun print(a:Activity,text:String,title:String){
        val manager=a.getSystemService(PrintManager::class.java)?:return
        manager.print("Radio IoT — $title",object:PrintDocumentAdapter(){
            private var attributes:PrintAttributes?=null
            private var pages:List<List<String>> = emptyList()
            private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=11f;typeface=Typeface.create("sans-serif",Typeface.NORMAL)}
            override fun onLayout(old:PrintAttributes?,new:PrintAttributes,cancel:CancellationSignal,cb:LayoutResultCallback,extras:Bundle?){
                if(cancel.isCanceled){cb.onLayoutCancelled();return}
                try {
                    attributes=new
                    val doc=PrintedPdfDocument(a,new)
                    val rect=doc.pageContentRect
                    val lines=mutableListOf<String>()
                    text.lineSequence().forEach{line->
                        var left=line
                        if(left.isEmpty())lines.add("")
                        while(left.isNotEmpty()){
                            val n=paint.breakText(left,true,(rect.width()-12).coerceAtLeast(20).toFloat(),null).coerceAtLeast(1)
                            val stop=if(n<left.length)left.take(n).lastIndexOf(' ').takeIf{it>0}?:n else n
                            lines.add(left.take(stop));left=left.drop(stop).trimStart()
                        }
                    }
                    pages=lines.chunked(((rect.height()-35)/15).coerceAtLeast(1));doc.close()
                    cb.onLayoutFinished(PrintDocumentInfo.Builder("Radio-IoT-diagnostic.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages.size).build(),old!=new)
                } catch(e:Exception){cb.onLayoutFailed(e.message)}
            }
            override fun onWrite(ranges:Array<out PageRange>,destination:ParcelFileDescriptor,cancel:CancellationSignal,cb:WriteResultCallback){
                val attrs=attributes?:run{cb.onWriteFailed("Paginare indisponibilă");return}
                try{
                    val doc=PrintedPdfDocument(a,attrs)
                    try{
                        val written=mutableListOf<PageRange>()
                        pages.forEachIndexed{i,lines->
                            if(cancel.isCanceled){cb.onWriteCancelled();return}
                            if(ranges.none{i>=it.start&&i<=it.end})return@forEachIndexed
                            val page=doc.startPage(i);val rect=page.info.contentRect
                            val canvas=page.canvas
                            // PrintedPdfDocument translates and clips its canvas to content margins.
                            lines.forEachIndexed{j,line->canvas.drawText(line,4f,14f+j*15f,paint)}
                            canvas.drawText("Radio & IoT  ·  ${i+1}/${pages.size}",4f,(rect.height()-5).toFloat(),paint)
                            doc.finishPage(page);written.add(PageRange(i,i))
                        }
                        if(cancel.isCanceled){cb.onWriteCancelled();return}
                        FileOutputStream(destination.fileDescriptor).use{doc.writeTo(it)}
                        cb.onWriteFinished(written.toTypedArray())
                    }finally{doc.close()}
                }catch(e:Exception){cb.onWriteFailed(e.message)}
            }
        },PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build())
    }
}
