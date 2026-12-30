package family

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable internal fun Modifier.sectionEntrance(section:Int,profile:String?):Modifier {
    val motion=remember(section,profile){ Animatable(0f) }
    LaunchedEffect(motion){motion.animateTo(1f,tween(270))}
    return graphicsLayer { alpha=motion.value; translationY=(1f-motion.value)*12.dp.toPx() }
}

@Composable internal fun IntroDial(){
    val progress=remember { Animatable(0f) }
    LaunchedEffect(Unit){progress.animateTo(1f,tween(1050,easing=FastOutSlowInEasing))}
    Box(Modifier.fillMaxWidth().height(172.dp),contentAlignment=Alignment.Center){
        Canvas(Modifier.size(164.dp)){
            val r=size.width*.43f
            for(i in 0 until 60){
                val a=i*PI/30-PI/2
                val v=Offset(cos(a).toFloat(),sin(a).toFloat())
                drawLine(if(i<progress.value*60) Ink else Panel,center+v*r,center+v*(r+if(i%5==0)9.dp.toPx() else 4.dp.toPx()),2.dp.toPx(),StrokeCap.Round)
            }
            for(i in 0..1){
                val a=(progress.value*1.6+i)*PI
                val point=center+Offset(cos(a).toFloat(),sin(a).toFloat())*r
                drawCircle(Panel,11.dp.toPx(),point)
                drawCircle(if(i==0)Ink else Color(0xffffab98),7.dp.toPx(),point)
            }
        }
        Box(Modifier.graphicsLayer { rotationZ=-24*(1-progress.value);scaleX=.7f+.3f*progress.value;scaleY=scaleX }){BrandMark(106)}
    }
}
