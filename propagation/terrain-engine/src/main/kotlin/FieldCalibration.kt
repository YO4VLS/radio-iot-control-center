package ro.radioiot.propagation.terrain

import kotlin.math.abs
import kotlin.math.ceil

/** Experimental constant RSSI offset, not a modification of ITM or a new propagation model.
 * Cell medians weight each sampled cell once; use independent campaigns on one unchanged RF setup. */
object FieldCalibration {
    const val MIN_CELLS=5
    data class Error(val bias:Double,val mae:Double,val p90:Double)
    data class Result(val offsetDb:Double,val trainingCells:Int,val validationCells:Int,
                      val trainingSamples:Int,val validationSamples:Int,
                      val trainingRejected:Int,val validationRejected:Int,
                      val before:Error,val after:Error) {
        // Conservative gate: a separate set must improve average absolute error
        // without worsening its tail. This is not a statistical guarantee.
        val accepted get()=after.mae<before.mae-1e-9 && after.p90<=before.p90+1e-9
    }
    class Insufficient(val train:Int,val validation:Int):IllegalArgumentException("CALIBRATION_CELLS")
    class Overlapping(val cells:Int):IllegalArgumentException("CALIBRATION_OVERLAP")

    private fun median(values:List<Double>):Double {
        require(values.isNotEmpty() && values.all { it.isFinite() })
        val list=values.sorted()
        return if(list.size%2==1) list[list.size/2]
            else list[list.size/2-1]/2+list[list.size/2]/2
    }

    private fun metrics(residuals:List<Double>,offset:Double):Error {
        val values=residuals.map { (it-offset).also { x -> require(x.isFinite()) } }
        val errors=values.map(::abs).sorted()
        return Error(values.average(),errors.average(),errors[ceil(.9*errors.size).toInt()-1])
    }

    fun fit(grid:Grid,training:Validation,validation:Validation):Result {
        fun groups(set:Validation)=set.pairs.filter { it.flags==0L }.groupBy {
            requireNotNull(grid.sampleIndex(it.sample.observation.point))
        }
        val train=groups(training)
        val test=groups(validation)
        val common=train.keys.intersect(test.keys)
        if(common.isNotEmpty()) throw Overlapping(common.size)
        if(train.size<MIN_CELLS || test.size<MIN_CELLS) throw Insufficient(train.size,test.size)
        val trainMedian=train.values.map { rows -> median(rows.map { it.delta }) }
        val testMedian=test.values.map { rows -> median(rows.map { it.delta }) }
        val offset=median(trainMedian)
        return Result(offset,train.size,test.size,train.values.sumOf { it.size },test.values.sumOf { it.size },
            training.excluded.values.sum()+training.pairs.count { it.flags!=0L },
            validation.excluded.values.sum()+validation.pairs.count { it.flags!=0L },
            metrics(testMedian,0.0),metrics(testMedian,offset))
    }

    /** Preview only after passing the held-out gate. Missing or warned cells stay masked. */
    fun corrected(result:Result,levels:List<Double?>,flags:List<Long>):List<Double?> {
        require(result.accepted && flags.size==levels.size)
        return levels.mapIndexed { i,value -> if(flags[i]!=0L) null else value?.plus(result.offsetDb)?.also { require(it.isFinite()) } }
    }
}
