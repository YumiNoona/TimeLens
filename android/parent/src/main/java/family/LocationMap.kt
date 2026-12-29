package family

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.http.HttpResponseCache
import androidx.compose.foundation.Canvas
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
    conn.setRequestProperty("User-Agent","TimeJudge/3.0 (+https://timelens.venusapp.in/privacy)")
    return conn.getInputStream().use { requireNotNull(BitmapFactory.decodeStream(it)) }
}

@Composable internal fun LocationMap(lat:Double,lon:Double) {
    var show by remember {mutableStateOf(false)}
    if(!show){
        OutlinedButton({show=true}){Text("Show map · OpenStreetMap")}
        Text("Loading tiles shares the surrounding map area with OpenStreetMap.",style=MaterialTheme.typography.bodySmall)
        return
    }
    val context=LocalContext.current
    val uri=LocalUriHandler.current
    var z by remember {mutableIntStateOf(15)}
    val n=1 shl z
    val x=(lon+180)/360*n
    val y=(1-asinh(tan(Math.toRadians(lat.coerceIn(-85.05,85.05))))/PI)/2*n
    val startX=floor(x-0.5).toInt()
    val startY=floor(y-0.5).toInt()
    val tiles=remember(z,startX,startY){mutableStateMapOf<Pair<Int,Int>,Bitmap>()}
    var failed by remember(z,startX,startY){mutableStateOf(false)}
    LaunchedEffect(z,startX,startY){
        withContext(Dispatchers.IO){
            runCatching { if(HttpResponseCache.getInstalled()==null)
                HttpResponseCache.install(File(context.cacheDir,"tiles"),24L*1024*1024) }
        }
        for(dx in 0..1)for(dy in 0..1)launch {
            val ix=startX+dx
            val iy=startY+dy
            try { tiles[ix to iy]=withContext(Dispatchers.IO){tile(z,Math.floorMod(ix,n),iy)} }
            catch(e:CancellationException){throw e}
            catch(_:Exception){failed=true}
        }
    }
    Card {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            for((idx,bitmap) in tiles) {
                drawImage(bitmap.asImageBitmap(),dstOffset=IntOffset(
                    ((idx.first-x+0.5)*size.width).roundToInt(),((idx.second-y+0.5)*size.height).roundToInt()),
                    dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
            }
            if(tiles.isNotEmpty()){
                drawCircle(Color.White,10.dp.toPx())
                drawCircle(Color(0xff006451),7.dp.toPx())
            }
        }
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            TextButton({runCatching {uri.openUri("https://www.openstreetmap.org/copyright")}},Modifier.weight(1f)){
                Text("© OpenStreetMap contributors",style=MaterialTheme.typography.labelSmall)
            }
            TextButton({z--},enabled=z>10){Text("−")}
            TextButton({z++},enabled=z<18){Text("+")}
        }
        if(failed)Text("Some tiles unavailable. Check the coordinates above.",Modifier.padding(10.dp))
    }
}
