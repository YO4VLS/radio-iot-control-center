package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Radio
import kotlin.math.floor

fun Grid.sampleIndex(p:GeoPoint):Int? {
    val distance = Radio.distance(origin,p)
    if (distance<=1000 || distance>radiusM) return null
    val (x,y) = project(p)
    val col = floor(x*side).toInt()
    val row = floor(y*side).toInt()
    if (col !in 0 until side || row !in 0 until side) return null
    val i = row*side+col
    return i.takeIf { range(it)>1000 && range(it)<=radiusM }
}

class MarginGrid(val grid:Grid,val values:List<Double?>,val flags:List<Long>) {
    init {
        require(values.size==grid.side*grid.side && flags.size==values.size)
        require(values.all { it==null || it.isFinite() })
    }
}

class Overlap(val layers:List<MarginGrid>) {
    init { require(layers.size in 2..4) }
    val grid = layers.first().grid
    val indices = Array(layers.size) { IntArray(grid.side*grid.side){-1} }
    // -2 outside reference, -1 incomplete, 0 gap, positive = number with margin >= 0.
    val count = IntArray(grid.side*grid.side){-2}
    init {
        for (i in count.indices) {
            if (i%grid.side==0 && Thread.currentThread().isInterrupted)
                throw java.util.concurrent.CancellationException()
            if (grid.range(i)<=1000 || grid.range(i)>grid.radiusM) continue
            val point = grid.point(i)
            var seen = 0
            var usable = 0
            for ((k,layer) in layers.withIndex()) {
                val j = if (grid.origin==layer.grid.origin && grid.side==layer.grid.side &&
                    grid.stepM==layer.grid.stepM && grid.radiusM==layer.grid.radiusM) i
                    else layer.grid.sampleIndex(point) ?: continue
                val value = layer.values[j] ?: continue
                indices[k][i]=j
                seen++
                if (value>=0) usable++
            }
            count[i] = if (seen==layers.size) usable else -1
        }
    }
}
