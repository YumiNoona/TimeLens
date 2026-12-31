package family

import androidx.core.content.edit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.http.HttpResponseCache
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.net.URL
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.*

private fun tile(z:Int,x:Int,y:Int):Bitmap {
    val conn=URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection()
    conn.connectTimeout=5000
    conn.readTimeout=7000
    conn.setRequestProperty("User-Agent","TimeJudge/4.0 (+https://timelens.venusapp.in/privacy)")
    return conn.getInputStream().use { requireNotNull(BitmapFactory.decodeStream(it)) }
}

internal val pinColors=listOf(Color(0xff425bc3),Color(0xffaf4428),Color(0xff5553b5),Color(0xffa32761))
internal data class Pin(val name:String,val position:Position,val color:Color,val live:Boolean=false,val id:String="")

@Composable internal fun LocationMap(lat:Double,lon:Double) =
    FamilyMap(listOf(Pin("Location",Position(0,lat,lon,0),pinColors.first())))

@Composable internal fun FamilyMap(pins:List<Pin>,route:List<Position> = emptyList()) {
    val points=if(route.isEmpty())pins.map { it.position } else route
    if(points.isEmpty())return
    val context=LocalContext.current
    val settings=context.profiles()
    var show by remember {mutableStateOf(settings.getBoolean("mapTiles",false))}
    if(!show){
        FilledTonalButton({show=true;settings.edit { putBoolean("mapTiles",true) }},Modifier.fillMaxWidth()){Text(if(route.isEmpty())"Show map · OpenStreetMap" else "Show route · OpenStreetMap")}
        Text("Loads nearby tiles from OpenStreetMap on each visit. Turn off in Manage.",style=MaterialTheme.typography.bodySmall)
        return
    }
    val uri=LocalUriHandler.current
    var zoom by remember {mutableIntStateOf(0)}
    var focus by remember {mutableStateOf<Position?>(null)}
    val frame=remember(points){Frame.fit(points)}
    val z=(frame.zoom+zoom).coerceIn(0,18)
    val n=1 shl z
    val x=(focus?.let { Frame.x(it) } ?: frame.x)*n
    val y=(focus?.let { Frame.y(it) } ?: frame.y)*n
    val startX=floor(x-.5).toInt()
    val startY=floor(y-.5).toInt()
    val tiles=remember(z,startX,startY){mutableStateMapOf<Pair<Int,Int>,Bitmap>()}
    var retry by remember(z,startX,startY){mutableIntStateOf(0)}
    var failed by remember(z,startX,startY){mutableStateOf(false)}
    LaunchedEffect(z,startX,startY,retry){
        failed=false
        withContext(Dispatchers.IO){
            runCatching { if(HttpResponseCache.getInstalled()==null)
                HttpResponseCache.install(File(context.cacheDir,"tiles"),24L*1024*1024) }
        }
        for(dx in 0..1)for(dy in 0..1)launch {
            val ix=startX+dx
            val iy=startY+dy
            if(iy !in 0 until n || tiles.containsKey(ix to iy))return@launch
            try { tiles[ix to iy]=withContext(Dispatchers.IO){tile(z,Math.floorMod(ix,n),iy)} }
            catch(e:CancellationException){throw e}
            catch(_:Exception){
                delay(3500)
                try { tiles[ix to iy]=withContext(Dispatchers.IO){tile(z,Math.floorMod(ix,n),iy)} }
                catch(e:CancellationException){throw e}
                catch(_:Exception){failed=true}
            }
        }
    }
    val wave=if(pins.any {it.live}) rememberInfiniteTransition(label="Live position").animateFloat(0f,1f,infiniteRepeatable(tween(1900,easing=LinearEasing)),label="Location pulse") else null
    Card(colors=CardDefaults.cardColors(containerColor=Panel)) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f).clipToBounds().pointerInput(x,y,z){
            detectTapGestures { tap ->
                val u=(x+tap.x/size.width-.5)/n
                val v=((y+tap.y/size.height-.5)/n).coerceIn(0.0,1.0)
                focus=Position(0,Math.toDegrees(atan(sinh(PI*(1-2*v)))),(u-floor(u))*360-180,0)
                if(z<18)zoom++
            }
        }) {
            fun screen(p:Position)=Offset(((Frame.near(Frame.x(p),x/n)*n-x+.5)*size.width).toFloat(),
                ((Frame.y(p)*n-y+.5)*size.height).toFloat())
            for((idx,bitmap) in tiles)drawImage(bitmap.asImageBitmap(),dstOffset=IntOffset(
                ((idx.first-x+.5)*size.width).roundToInt(),((idx.second-y+.5)*size.height).roundToInt()),
                dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
            for(i in 1 until route.size){
                val a=route[i-1]
                val b=route[i]
                if(b.at-a.at<=Journey.GAP){
                    drawLine(Color.White,screen(a),screen(b),5.dp.toPx())
                    drawLine(pinColors.first(),screen(a),screen(b),3.dp.toPx())
                }
            }
            if(route.isNotEmpty()){
                route.forEach { drawCircle(pinColors.first(),2.dp.toPx(),screen(it)) }
                drawCircle(Color.White,8.dp.toPx(),screen(route.first()))
                drawCircle(pinColors[1],5.dp.toPx(),screen(route.first()))
            }
            val seen=mutableListOf<Offset>()
            for(pin in pins){
                val at=screen(pin.position)
                val overlaps=seen.count { (it-at).getDistance()<35.dp.toPx() }
                seen.add(at)
                val marker=at+Offset(0f,(if(at.y<size.height/2)1 else -1)*overlaps*36.dp.toPx())
                if(pin.live){
                    val t=wave?.value ?: 0f
                    drawCircle(pin.color.copy(alpha=.3f*(1-t)),(19+20*t).dp.toPx(),marker)
                }
                drawLine(pin.color,at,marker,2.dp.toPx())
                drawCircle(Color.White,17.dp.toPx(),marker)
                drawCircle(pin.color,14.dp.toPx(),marker,style=Stroke(2.dp.toPx()))
                if(pin.live)drawCircle(pin.color,14.dp.toPx(),marker)
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                    textSize=14.dp.toPx()
                    textAlign=android.graphics.Paint.Align.CENTER
                    isFakeBoldText=true
                    color=if(pin.live)android.graphics.Color.WHITE else android.graphics.Color.rgb(16,62,57)
                }
                drawContext.canvas.nativeCanvas.drawText(pin.name.take(1).uppercase(),marker.x,marker.y-(paint.ascent()+paint.descent())/2,paint)
            }
        }
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            TextButton({runCatching {uri.openUri("https://www.openstreetmap.org/copyright")}},Modifier.weight(1f)){
                Text("© OpenStreetMap contributors",style=MaterialTheme.typography.labelSmall)
            }
            TextButton({zoom=0;focus=null},Modifier.width(56.dp)){Text("Fit")}
            TextButton({zoom--},Modifier.width(44.dp),enabled=z>0){Text("−")}
            TextButton({zoom++},Modifier.width(44.dp),enabled=z<18){Text("+")}
        }
        if(failed)TextButton({retry++},Modifier.fillMaxWidth()){Text("Some streets unavailable · Retry map") }
    }
}
