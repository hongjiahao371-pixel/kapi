@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kapi.core.llm.*
import kapi.ledger.llm.ReferenceRateClient
import kotlinx.coroutines.launch
import java.time.*

@Composable internal fun AmountCalculatorSheet(initial:String,onDismiss:()->Unit,onUse:(String)->Unit) {
    var expression by rememberSaveable {mutableStateOf(initial)}
    var replace by rememberSaveable {mutableStateOf(true)}
    val result=remember(expression) {runCatching {AmountCalculator.evaluate(expression)}}
    CategorySelectionSheet(onDismiss=onDismiss) {
        PageHeader("金额计算",onBack=onDismiss,close=true)
        Column(Modifier.fillMaxWidth().padding(horizontal=KapiPageMargin).navigationBarsPadding(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(expression.ifBlank {"0"},fontSize=27.sp,color=Ink,modifier=Modifier.fillMaxWidth().heightIn(min=40.dp).testTag("calculator.expression"),maxLines=3)
            Text(result.getOrNull()?.let {"= $it"} ?: "输入完整算式后计算",color=InkSoft,style=MaterialTheme.typography.bodyMedium)
            listOf(listOf("清空","(",")","⌫"),listOf("7","8","9","÷"),listOf("4","5","6","×"),listOf("1","2","3","−"),listOf("0",".","%","+")).forEach {keys->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {keys.forEach {key->
                    AppSecondaryButton(modifier=Modifier.weight(1f).height(49.dp).testTag("calculator.key.$key"),onClick={
                        expression=when(key) {"清空"->"";"⌫"->expression.dropLast(1);else->if(replace && (key.first().isDigit() || key in listOf(".","(")))key else (expression+key).take(160)}
                        replace=false
                    }) {Text(key,fontSize=if(key=="清空")15.sp else 22.sp)}
                }}
            }
            if(result.isFailure && expression.isNotEmpty())Text(result.exceptionOrNull()?.message ?: "请检查算式",color=InkSoft,style=MaterialTheme.typography.bodySmall)
            AppPrimaryButton(onClick={onUse(result.getOrThrow())},enabled=result.isSuccess,modifier=Modifier.fillMaxWidth().testTag("calculator.use")) {Text("使用金额")}
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable internal fun CurrencyConversionSheet(initial:String?,at:Long,suggestedCode:String?=null,suggestedAmount:String="",onDismiss:()->Unit,onUse:(CurrencyConversion?)->Unit) {
    val existing=remember(initial) {CurrencyConversion.decode(initial)}
    var code by rememberSaveable {mutableStateOf(existing?.currency ?: suggestedCode ?: "")}
    var original by rememberSaveable {mutableStateOf(existing?.originalAmount ?: suggestedAmount)}
    var rate by rememberSaveable {mutableStateOf(existing?.rateToCny.orEmpty())}
    val day=remember(at) {Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString()}
    var rateDate by rememberSaveable {mutableStateOf(existing?.rateDate ?: day)}
    var source by rememberSaveable {mutableStateOf(existing?.source ?: "手动汇率")}
    var settled by rememberSaveable {mutableStateOf(existing?.kind=="SETTLED")}
    var actual by rememberSaveable {mutableStateOf(existing?.takeIf {it.kind=="SETTLED"}?.let {Money.toYuanDisplay(it.baseAmountMinor)}.orEmpty())}
    var loading by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    var calculator by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val conversion=runCatching {
        if(code=="CNY") ForeignMoney.identifiedCny(original,day)
        else if(settled) ForeignMoney.settled(code,original,requireNotNull(Money.parse(actual)?.minor),day)
        else ForeignMoney.reference(code,original,rate,rateDate,source)
    }.getOrNull()
    CategorySelectionSheet(onDismiss=onDismiss) {
        PageHeader("币种与换算",onBack=onDismiss,close=true)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal=KapiPageMargin).navigationBarsPadding(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("原币保留，折合人民币计入统计。请核对银行卡实际扣款。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                ForeignMoney.labels.forEach {(c,label)->ChoiceChip(code==c,{code=c;rate="";settled=false;source="手动汇率";rateDate=day;error=null},{Text("$label $c")},enabled=!loading)}
            }
            OutlinedTextField(original,{original=it;error=null},label={Text("原币金额")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth().testTag("fx.original").semantics {contentDescription="外币原币金额"})
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                AppTextButton(onClick={calculator=true}) {Text("计算原币金额")}
                AppTextButton(enabled=code.isNotEmpty()&&code!="CNY"&&!loading,onClick={
                    loading=true;error=null;val requestedCode=code
                    scope.launch {try {val q=ReferenceRateClient.fetch(requestedCode,day);rate=q.rate;rateDate=q.date;source=q.source;settled=false}
                    catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch(e:Exception){error=e.message ?: "汇率获取失败，可手动填写"} finally {loading=false}}
                }) {Text(if(loading)"获取中…" else "获取参考汇率")}
            }
            if(code!="CNY"&&!settled)OutlinedTextField(rate,{rate=it;source="手动汇率";rateDate=day},enabled=!loading,label={Text("1 "+code.ifBlank {"单位外币"}+" = 多少人民币")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.fillMaxWidth().testTag("fx.rate").semantics {contentDescription="外币换算汇率"})
            Text(if(settled)"以你核对的人民币扣款为准，汇率只作记录。" else "$source · $rateDate；参考汇率与银行卡结算可能不同。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
            if(code!="CNY")Row(Modifier.fillMaxWidth().clickable {settled=!settled}) {Checkbox(settled,{settled=it});Text("已有人民币实际扣款",modifier=Modifier.padding(top=12.dp))}
            if(settled)OutlinedTextField(actual,{actual=it},label={Text("实际扣款（人民币）")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.fillMaxWidth().testTag("fx.actual").semantics {contentDescription="人民币实际扣款"})
            Text(conversion?.let {(if(settled)"人民币实付 " else "参考折合 ")+"¥"+Money.toYuanDisplay(it.baseAmountMinor)} ?: "请补全币种、原币金额和汇率",color=BrandDeep,fontSize=21.sp,modifier=Modifier.testTag("fx.preview"))
            error?.let {Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall)}
            AppPrimaryButton(enabled=conversion!=null&&!loading,onClick={onUse(conversion)},modifier=Modifier.fillMaxWidth().testTag("fx.use")) {Text("使用并返回核对")}
            if(existing!=null)AppTextButton(onClick={onUse(null)},modifier=Modifier.fillMaxWidth()) {Text("移除外币信息，保留人民币金额")}
            Spacer(Modifier.height(12.dp))
        }
    }
    if(calculator)AmountCalculatorSheet(original,{calculator=false}){original=it;calculator=false}
}
