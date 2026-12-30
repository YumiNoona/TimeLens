package family

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable internal fun PairingPanel(name:String,code:String,seconds:Long,matching:Boolean,renew:()->Unit){
    val valid=seconds>0 && code.length==(if(matching)6 else 5)
    val heading=when { !valid->"Pairing code expired"; matching->"Compare the numbers"; else->"Connect "+name }
    Surface(shape=RoundedCornerShape(30.dp),color=Panel){
        Column(Modifier.fillMaxWidth().padding(22.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
            Text(if(matching)"STEP 2 OF 2" else "STEP 1 OF 2",color=Ink,style=MaterialTheme.typography.labelMedium,letterSpacing=1.sp)
            Text(heading,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
            if(valid){
                AnimatedContent(code,label="Pairing code"){ value ->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        value.forEach { ch->
                            Box(Modifier.weight(1f).heightIn(min=64.dp).background(judgeScheme.secondaryContainer,RoundedCornerShape(14.dp)),
                                contentAlignment=Alignment.Center){
                                Text(ch.toString(),color=Mint,fontSize=26.sp,fontWeight=FontWeight.Bold,fontFamily=FontFamily.Monospace)
                            }
                        }
                    }
                }
                LinearProgressIndicator(progress={seconds/180f},modifier=Modifier.fillMaxWidth().height(5.dp))
                Text(if(matching)"Check all six digits on both phones. If they match, tap Share in TimeLens."
                    else "On the other phone, open TimeLens → Settings → Family. Enter these five characters and tap Check code.")
                if(!matching)Text("Already using Telegram? Tap Pair TimeJudge in Family first. Keep this screen open.",color=Muted,style=MaterialTheme.typography.bodyMedium)
            }else Text("Create a fresh code to try again. Codes last three minutes.",color=Muted)
            Row(verticalAlignment=Alignment.CenterVertically){
                if(valid)Text("%d:%02d left".format(seconds/60,seconds%60),color=Ink,modifier=Modifier.weight(1f))
                FilledTonalButton(renew){Text("New code")}
            }
        }
    }
}
