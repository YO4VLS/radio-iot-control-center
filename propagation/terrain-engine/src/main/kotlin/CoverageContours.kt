package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint

/** Boundaries of qualifying sampled cells, not an interpolated RF isoline.
 * LOWER: adjacent cell has a valid estimate below threshold.
 * LIMIT: adjacent cell is absent, uncomputed, or outside the model domain. */
enum class BoundaryKind { LOWER, LIMIT }
data class CoverageEdge(val start:GeoPoint,val end:GeoPoint,val kind:BoundaryKind)

object CoverageContours {
    /** With [minCells] patches smaller than that, covered or not, get no outline; their cells keep their colour. */
    fun edges(grid:Grid,values:List<Double?>,threshold:Double,minCells:Int=1):List<CoverageEdge> {
        val n=grid.side
        require(values.size==n*n && threshold.isFinite() && values.all { it==null || it.isFinite() })
        fun state(row:Int,col:Int):Int {
            if(row !in 0 until n || col !in 0 until n) return -1
            val i=row*n+col
            if(grid.range(i)<=1000 || grid.range(i)>grid.radiusM) return -1
            val v=values[i] ?: return -1
            return if(v>=threshold) 1 else 0
        }
        val small=BooleanArray(n*n)
        if(minCells>1) {
            val seen=BooleanArray(n*n);val queue=IntArray(n*n)
            for(first in 0 until n*n) if(!seen[first] && state(first/n,first%n)>=0) {
                val kind=state(first/n,first%n)
                var head=0;var tail=0
                queue[tail++]=first;seen[first]=true
                while(head<tail) {
                    val i=queue[head++];val r=i/n;val c=i%n
                    for((y,x) in arrayOf(r-1 to c,r+1 to c,r to c-1,r to c+1)) if(state(y,x)==kind && !seen[y*n+x]) { seen[y*n+x]=true;queue[tail++]=y*n+x }
                }
                if(tail<minCells) for(k in 0 until tail) small[queue[k]]=true
            }
        }
        fun isSmall(row:Int,col:Int)=row in 0 until n && col in 0 until n && small[row*n+col]
        fun boundary(a:Int,b:Int):BoundaryKind? {
            if(a==1 && b!=1) return if(b==0) BoundaryKind.LOWER else BoundaryKind.LIMIT
            if(b==1 && a!=1) return if(a==0) BoundaryKind.LOWER else BoundaryKind.LIMIT
            return null
        }
        val result=ArrayList<CoverageEdge>()
        // Keep individual cell edges: projection follows the actual metric grid.
        fun add(x1:Int,y1:Int,x2:Int,y2:Int,k:BoundaryKind?) {
            if(k!=null) result.add(CoverageEdge(grid.unproject(x1.toDouble()/n,y1.toDouble()/n),
                grid.unproject(x2.toDouble()/n,y2.toDouble()/n),k))
        }
        for(r in 0..n) {
            for(c in 0 until n) if(!isSmall(r-1,c) && !isSmall(r,c)) add(c,r,c+1,r,boundary(state(r-1,c),state(r,c)))
        }
        for(c in 0..n) {
            for(r in 0 until n) if(!isSmall(r,c-1) && !isSmall(r,c)) add(c,r,c,r+1,boundary(state(r,c-1),state(r,c)))
        }
        return result
    }

    /** RFC 7946: never draw a spurious line across the globe at the antimeridian.
     * Each segment is no longer than one grid cell; split its straight GeoJSON
     * representation at +/-180, preserving both endpoints. */
    fun split(edge:CoverageEdge):List<Pair<GeoPoint,GeoPoint>> {
        val a=edge.start; val b=edge.end
        val delta=b.longitudeDeg-a.longitudeDeg
        if(kotlin.math.abs(delta)<=180) return listOf(a to b)
        val adjusted=b.longitudeDeg+if(delta>180) -360.0 else 360.0
        val seam=if(delta>180) -180.0 else 180.0
        val d=adjusted-a.longitudeDeg
        if(d==0.0) return listOf(a to GeoPoint(b.latitudeDeg,a.longitudeDeg))
        val t=((seam-a.longitudeDeg)/d).coerceIn(0.0,1.0)
        val lat=a.latitudeDeg+(b.latitudeDeg-a.latitudeDeg)*t
        return listOf(a to GeoPoint(lat,seam),GeoPoint(lat,-seam) to b).filter { it.first!=it.second }
    }
}
