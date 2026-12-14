package kapi.ledger.auto

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.widget.*
import kapi.core.llm.AmountCalculator

/** Inline in the existing confirmation card; no second overlay or extra permission. */
internal object NativeAmountCalculator {
    fun button(ctx:Context,label:String,primary:Boolean=false,onClick:()->Unit):Button {
        fun dp(v:Int)=(v*ctx.resources.displayMetrics.density).toInt()
        return Button(ctx).apply {
            text=label;isAllCaps=false;textSize=if(label.length>2 || label in listOf("取消","清空"))15f else 22f
            minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0
            setPadding(0,0,0,0);includeFontPadding=false
            setTextColor(Color.parseColor(if(primary) "#FFFFFF" else "#2366C8"))
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            elevation=0f;stateListAnimator=null
            val shape=GradientDrawable().apply {
                setColor(Color.parseColor(if(primary) "#256AF0" else "#F9FBFE"))
                cornerRadius=dp(24).toFloat()
                if(!primary)setStroke(dp(1),Color.parseColor("#E7EBF1"))
            }
            backgroundTintList=null
            background=RippleDrawable(ColorStateList.valueOf(Color.parseColor("#15256AF0")),shape,null)
            setOnClickListener {onClick()}
        }
    }
    fun panel(ctx:Context,initial:String,onUse:(String)->Unit,onClose:()->Unit):LinearLayout {
        fun dp(v:Int)=(v*ctx.resources.displayMetrics.density).toInt()
        var expression=initial;var replace=true
        val panel=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(12))}
        val display=TextView(ctx).apply {text=expression;textSize=23f;setTextColor(Color.parseColor("#203139"));setPadding(0,dp(8),0,dp(8));contentDescription="计算算式"}
        val preview=TextView(ctx).apply {textSize=13f;setTextColor(Color.parseColor("#66737C"))}
        panel.addView(display);panel.addView(preview)
        fun refresh(){display.text=expression.ifBlank {"0"};preview.text=runCatching {"= "+AmountCalculator.evaluate(expression)}.getOrElse {it.message ?: "请输入完整算式"}}
        val actions=LinearLayout(ctx).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER;setPadding(0,dp(4),0,dp(10))}
        actions.addView(button(ctx,"取消",onClick=onClose),LinearLayout.LayoutParams(0,dp(44),1f).apply {marginEnd=dp(8)})
        actions.addView(button(ctx,"使用金额",true) {runCatching {AmountCalculator.evaluate(expression)}.onSuccess(onUse).onFailure {preview.text=it.message}},LinearLayout.LayoutParams(0,dp(44),1f))
        panel.addView(actions)
        for(keys in listOf(listOf("清空","(",")","⌫"),listOf("7","8","9","÷"),listOf("4","5","6","×"),listOf("1","2","3","−"),listOf("0",".","%","+"))) {
            val row=LinearLayout(ctx).apply {orientation=LinearLayout.HORIZONTAL}
            for(key in keys)row.addView(button(ctx,key) {
                expression=when(key) {"清空"->"";"⌫"->expression.dropLast(1);else->if(replace&&(key.first().isDigit()||key in listOf(".","(")))key else (expression+key).take(160)}
                replace=false;refresh()
            }.apply {contentDescription="计算键$key"},LinearLayout.LayoutParams(0,dp(48),1f).apply {setMargins(dp(3),dp(3),dp(3),dp(3))})
            panel.addView(row)
        }
        refresh();return panel
    }
}
