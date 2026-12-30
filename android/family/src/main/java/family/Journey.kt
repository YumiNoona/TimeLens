package family

import kotlin.math.*

data class Landmark(val name:String,val center:Position,val radius:Int)
data class Visit(val label:String,val point:Position,val start:Long,val end:Long)
object Journey {
    const val GAP=900000L
    fun visits(points:List<Position>,places:List<Landmark>,from:Long,until:Long):List<Visit> {
        val visits=mutableListOf<Visit>()
        var start:Position?=null
        var last:Position?=null
        var place:Landmark?=null
        fun finish(){
            val first=start ?:return
            val end=last?.at ?:return
            val a=max(from,first.at)
            val b=min(until,end)
            if(b>a && (place!=null || end-first.at>=300000))
                visits+=Visit(place?.name ?: "Unlabelled stop",first,a,b)
        }
        for(p in points){
            if(p.accuracy>100)continue
            val near=places.filter { p.distance(it.center)<=it.radius && p.accuracy<=it.radius/2 }
                .minByOrNull { p.distance(it.center) }
            val anchor=start
            if(anchor==null || p.at-checkNotNull(last).at>GAP || place!=near ||
                (near==null && anchor.distance(p)>80)){
                finish()
                start=p
                place=near
            }
            last=p
        }
        finish()
        return visits
    }
}

data class Frame(val x:Double,val y:Double,val zoom:Int) {
    companion object {
        fun x(p:Position)=(p.lon+180)/360
        fun y(p:Position)=(1-asinh(tan(Math.toRadians(p.lat.coerceIn(-85.05,85.05))))/PI)/2
        fun near(x:Double,center:Double)=x-round(x-center)
        fun fit(points:List<Position>):Frame {
            val ref=x(points.first())
            val xs=points.map { near(x(it),ref) }
            val ys=points.map { y(it) }
            val span=max(xs.max()-xs.min(),ys.max()-ys.min())
            val zoom=if(span==0.0)15 else floor(log2(.74/span)).toInt().coerceIn(0,16)
            return Frame((xs.max()+xs.min())/2,(ys.max()+ys.min())/2,zoom)
        }
    }
}
