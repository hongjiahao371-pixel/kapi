package kapi.ledger.auto

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import android.view.View
import android.widget.*
import kapi.core.auto.ForeignReceipt
import kapi.core.llm.*

/** The unresolved original amount is never placed in a CNY editable amount field. */
internal object NativeCurrencyReview {
    fun card(context:Context,receipt:ForeignReceipt.Receipt,day:String,
        fetch:(String,(Result<kapi.ledger.llm.ReferenceRateClient.Quote>)->Unit)->Unit,
        onUse:(CurrencyConversion)->Unit,onDismiss:()->Unit):LinearLayout {
        val density=context.resources.displayMetrics.density
        fun dp(n:Int)=(n*density).toInt()
        fun label(value:String,size:Float=15f)=TextView(context).apply {text=value;textSize=size;setTextColor(Color.parseColor("#171E2E"));setPadding(0,dp(6),0,dp(6))}
        fun pill(fill:String)=GradientDrawable().apply {setColor(Color.parseColor(fill));cornerRadius=dp(23).toFloat()}
        fun button(value:String)=Button(context).apply {text=value;isAllCaps=false;textSize=14f;minHeight=dp(44);background=pill("#F3F6FA");setTextColor(Color.parseColor("#285EAB"));stateListAnimator=null;elevation=0f}
        val root=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(16));background=GradientDrawable().apply {setColor(Color.WHITE);cornerRadius=dp(28).toFloat()}}
        root.addView(label("核对币种与金额",18f))
        val moneyTitle=label((receipt.currency ?: "币种待确认")+" "+receipt.amount,24f);root.addView(moneyTitle)
        root.addView(label("请确认币种；原币金额不会直接计入人民币账本。",12f))
        val body=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}
        root.addView(ScrollView(context).apply {addView(body)},LinearLayout.LayoutParams(-1,dp(330)))
        var code=receipt.currency.orEmpty();var source="手动汇率";var rateDate=day;var loading=false
        val choices=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}
        val entries=ForeignMoney.labels.entries.toList().sortedBy {if(it.key in receipt.candidates)0 else 1}
        val buttons=mutableMapOf<String,Button>()
        entries.chunked(3).forEach {group->val row=LinearLayout(context);group.forEach {(c,name)->
            val b=button(name).apply {contentDescription="选择币种 $c"};buttons[c]=b;row.addView(b,LinearLayout.LayoutParams(0,dp(44),1f))
        };choices.addView(row)}
        body.addView(choices)
        val original=EditText(context).apply {setText(receipt.amount);hint="原币金额";contentDescription="外币原币金额";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setSingleLine()}
        body.addView(original)
        val fetchButton=button("获取参考汇率");body.addView(fetchButton)
        val rate=EditText(context).apply {hint="1 单位外币 = 多少人民币";contentDescription="外币换算汇率";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setSingleLine()};body.addView(rate)
        val actualToggle=CheckBox(context).apply {text="已有人民币实际扣款"};body.addView(actualToggle)
        val actual=EditText(context).apply {hint="人民币实际扣款";contentDescription="人民币实际扣款";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setSingleLine()};body.addView(actual)
        val preview=label("请选择币种并核对金额",18f);root.addView(preview)
        val error=label("",12f);body.addView(error)
        val use=button("使用并返回核对").apply {contentDescription="使用币种换算"};root.addView(use)
        root.addView(button("稍后核对").apply {setOnClickListener {onDismiss()}})
        fun conversion()=runCatching {
            when {code=="CNY"->ForeignMoney.identifiedCny(original.text.toString(),day)
                actualToggle.isChecked->ForeignMoney.settled(code,original.text.toString(),requireNotNull(Money.parse(actual.text.toString())?.minor),day)
                else->ForeignMoney.reference(code,original.text.toString(),rate.text.toString(),rateDate,source)}
        }.getOrNull()
        fun refresh() {
            buttons.forEach {(c,b)->b.isSelected=c==code;b.alpha=if(loading).55f else 1f;b.isEnabled=!loading
                b.background=pill(if(c==code)"#E7F0FF" else "#F4F6F9");b.setTextColor(Color.parseColor(if(c==code)"#215AB8" else "#566274"))}
            moneyTitle.text=(ForeignMoney.labels[code] ?: "币种待确认")+" "+original.text.toString()
            val foreign=code!="CNY"
            rate.visibility=if(foreign && !actualToggle.isChecked)View.VISIBLE else View.GONE
            actualToggle.visibility=if(foreign)View.VISIBLE else View.GONE
            actual.visibility=if(foreign && actualToggle.isChecked)View.VISIBLE else View.GONE
            fetchButton.visibility=if(foreign)View.VISIBLE else View.GONE;fetchButton.isEnabled=code.isNotEmpty()&&!loading
            val fx=conversion();preview.text=fx?.let {"人民币 ¥"+Money.toYuanDisplay(it.baseAmountMinor)} ?: "请选择币种并核对金额"
            use.isEnabled=fx!=null&&!loading;use.background=pill(if(use.isEnabled)"#2164E8" else "#E9EDF3");use.setTextColor(Color.parseColor(if(use.isEnabled)"#FFFFFF" else "#8490A3"))
        }
        fun watch(edit:EditText,changed:()->Unit={}) {edit.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){changed();refresh()}
            override fun afterTextChanged(s:Editable?){}
        })}
        buttons.forEach {(c,b)->b.setOnClickListener {code=c;source="手动汇率";rateDate=day;rate.setText("");actualToggle.isChecked=false;error.text="";refresh()}}
        watch(original);watch(rate){source="手动汇率";rateDate=day};watch(actual)
        actualToggle.setOnCheckedChangeListener {_,_->refresh()}
        fetchButton.setOnClickListener {
            val requested=code;loading=true;error.text="获取中…";refresh()
            fetch(requested) {result->
                loading=false
                if(requested==code)result.onSuccess {q->rate.setText(q.rate);source=q.source;rateDate=q.date;error.text="参考汇率 · ${q.date}，请核对实际扣款"}.onFailure {error.text="汇率暂不可用，请手动填写或核对人民币扣款"}
                refresh()
            }
        }
        use.setOnClickListener {conversion()?.let(onUse)}
        refresh();return root
    }
}
