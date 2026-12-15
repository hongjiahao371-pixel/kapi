package kapi.ledger.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** One action material on pages and dialogs. Keep Material semantics, focus and cancellation;
 * the light rim and elastic response add no background animation or per-button blur pass. */
@Composable private fun ActionButton(onClick:()->Unit, modifier:Modifier, enabled:Boolean,
    shape:Shape, colors:ButtonColors, contentPadding:PaddingValues, primary:Boolean, textOnly:Boolean = false,
    content:@Composable RowScope.()->Unit) {
    val source=remember { MutableInteractionSource() }
    val base=if(enabled) colors.containerColor else colors.disabledContainerColor
    val fill = when {
        textOnly -> Color.Transparent
        base.alpha == 0f -> kapiVisual().raised.copy(alpha = if (enabled) .68f else .34f)
        else -> base
    }
    androidx.compose.material3.Button(onClick=onClick,enabled=enabled,shape=shape,
        interactionSource=source,elevation=null,contentPadding=contentPadding,
        colors=colors.copy(containerColor=Color.Transparent,disabledContainerColor=Color.Transparent),
        modifier=modifier.heightIn(min=48.dp).kapiControlFeedback(source, shape,
            strong = primary, enabled = enabled, fill = fill,
            raisedCap = primary && enabled && shape == KapiPrimaryActionShape && base == kapiVisual().accent),
        content=content)
}

@Composable internal fun AppPrimaryButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=androidx.compose.foundation.shape.CircleShape,colors:ButtonColors=ButtonDefaults.buttonColors(containerColor=kapiVisual().accent,contentColor=kapiVisual().onAccent),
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
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.IconButton(onClick=onClick, enabled=enabled, interactionSource=source,
        modifier=modifier.sizeIn(minWidth=48.dp,minHeight=48.dp)
            .kapiControlFeedback(source, androidx.compose.foundation.shape.CircleShape, enabled=enabled),
        content=content)
}
