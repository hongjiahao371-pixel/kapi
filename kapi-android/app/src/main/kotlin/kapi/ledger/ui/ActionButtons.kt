package kapi.ledger.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** One action material on pages and dialogs. Keep Material semantics, focus and cancellation;
 * the light rim and elastic response add no background animation or per-button blur pass. */
@Composable private fun ActionButton(onClick:()->Unit, modifier:Modifier, enabled:Boolean,
    shape:Shape, colors:ButtonColors, contentPadding:PaddingValues, primary:Boolean, textOnly:Boolean = false,
    content:@Composable RowScope.()->Unit) {
    val source=remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressure by animateFloatAsState(if(pressed && enabled) 1f else 0f,
        spring(dampingRatio=.78f,stiffness=520f),label="actionPressure")
    val dark=LocalKapiDark.current
    val base=if(enabled) colors.containerColor else colors.disabledContainerColor
    val neutral=if(dark) Color(0xFF353C48) else Color.White
    val fill=if(textOnly) Color.Transparent else if(base.alpha==0f) neutral.copy(alpha=if(enabled) .64f else .12f) else base
    val rim=if(textOnly) Color.Transparent else if(primary) Color.White.copy(alpha=if(dark) .22f else .30f)
        else (if(dark) Color.White else Color(0xFF63738B)).copy(alpha=if(dark) .15f else .14f)
    androidx.compose.material3.Button(onClick=onClick,enabled=enabled,shape=shape,
        interactionSource=source,elevation=null,contentPadding=contentPadding,
        colors=colors.copy(containerColor=Color.Transparent,disabledContainerColor=Color.Transparent),
        modifier=modifier.heightIn(min=48.dp).graphicsLayer {
            scaleX=1f+.003f*pressure; scaleY=1f-.018f*pressure
        }.clip(shape).background(Brush.verticalGradient(listOf(
            fill,if(primary) fill else fill.copy(alpha=fill.alpha*.82f))))
            .border(.7.dp,Brush.verticalGradient(listOf(rim,Color.Transparent)),shape)
            .background((if(textOnly) Brand else if(primary) Color.Black else Color.White).copy(alpha=(if(primary) .035f else .08f)*pressure))) { content() }
}

@Composable internal fun AppPrimaryButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=androidx.compose.foundation.shape.CircleShape,colors:ButtonColors=ButtonDefaults.buttonColors(),
    contentPadding:PaddingValues=PaddingValues(horizontal=20.dp,vertical=12.dp),content:@Composable RowScope.()->Unit) =
    ActionButton(onClick,modifier,enabled,shape,colors,contentPadding,true,content=content)

@Composable internal fun AppSecondaryButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=androidx.compose.foundation.shape.CircleShape,colors:ButtonColors=ButtonDefaults.outlinedButtonColors(contentColor=BrandDeep),
    contentPadding:PaddingValues=PaddingValues(horizontal=20.dp,vertical=12.dp),
    content:@Composable RowScope.()->Unit) = ActionButton(onClick,modifier,enabled,shape,colors,contentPadding,false,content=content)

@Composable internal fun AppTonalButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=androidx.compose.foundation.shape.CircleShape,colors:ButtonColors=ButtonDefaults.filledTonalButtonColors(containerColor=BrandSoft,contentColor=BrandDeep),
    contentPadding:PaddingValues=PaddingValues(horizontal=20.dp,vertical=12.dp),content:@Composable RowScope.()->Unit) =
    ActionButton(onClick,modifier,enabled,shape,colors,contentPadding,false,content=content)

@Composable internal fun AppTextButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=androidx.compose.foundation.shape.CircleShape,colors:ButtonColors=ButtonDefaults.textButtonColors(contentColor=BrandDeep),
    contentPadding:PaddingValues=PaddingValues(horizontal=12.dp,vertical=10.dp),content:@Composable RowScope.()->Unit) =
    ActionButton(onClick,modifier,enabled,shape,colors,contentPadding,false,textOnly=true,content=content)

@Composable internal fun AppIconButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    content:@Composable ()->Unit) {
    val source=remember { MutableInteractionSource() }; val pressed by source.collectIsPressedAsState()
    val pressure by animateFloatAsState(if(pressed && enabled) 1f else 0f,
        spring(dampingRatio=.78f,stiffness=520f),label="iconPressure")
    androidx.compose.material3.IconButton(onClick=onClick,enabled=enabled,interactionSource=source,
        modifier=modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).graphicsLayer {
            scaleX=1f+.003f*pressure;scaleY=1f-.018f*pressure
        },content=content)
}
