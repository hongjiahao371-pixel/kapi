package kapi.ledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.core.llm.Money
import kapi.ledger.data.*
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Editing is a separate review page. Only the explicit Save action writes. */
@Composable
internal fun TransactionEditDialog(txn:TxnEntity,vm:LedgerViewModel,onDismiss:()->Unit,onAskDelete:(()->Unit)?=null) {
    val permission by produceState(!kapi.core.sync.SyncNamespace.isFamilyId(txn.ledgerId) to (null as String?),txn.id) {
        value=vm.familyPermissions(txn.id)
    }
    val editable=permission.first
    val categories by vm.categories.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val fmt=remember {DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)}
    var amount by rememberSaveable(txn.id) {mutableStateOf(Money.toYuanDisplay(txn.amountMinor))}
    var currencyJson by rememberSaveable(txn.id) {mutableStateOf(txn.currencyConversionJson)}
    var calculator by remember {mutableStateOf(false)}
    var currencyChooser by remember {mutableStateOf(false)}
    val suggestedStore=remember(txn) { recoveredBranch(txn) }
    var merchant by rememberSaveable(txn.id) {mutableStateOf(txn.merchant.orEmpty())}
    var note by rememberSaveable(txn.id) {mutableStateOf(txn.note.orEmpty())}
    var time by rememberSaveable(txn.id) {mutableStateOf(fmt.format(Instant.ofEpochMilli(txn.occurredAt).atZone(ZoneId.systemDefault())))}
    var direction by rememberSaveable(txn.id) {mutableStateOf(txn.direction)}
    var category by rememberSaveable(txn.id) {mutableStateOf(txn.categoryId)}
    var account by rememberSaveable(txn.id) {mutableStateOf(txn.accountId)}
    var choosingCategory by remember {mutableStateOf(false)}
    var choosingAccount by remember {mutableStateOf(false)}
    var closing by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    fun unfocus() {focus.clearFocus();keyboard?.hide()}
    val close={ if(!busy&&!closing) {unfocus();closing=true} }
    val chosen=categories.firstOrNull {it.id==category}
    val parent=categories.firstOrNull {it.id==chosen?.parentId}
    val categoryName=if(parent!=null) parent.name+" / "+chosen?.name else chosen?.name ?: "未分类"
    FullPageDialog(onDismiss=close,closing=closing,onClosed=onDismiss) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            KapiScreenTitle(if (editable) "编辑账单" else "账单详情", onBack = close, close = true, backLabel = "关闭")
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=KapiPageMargin).padding(top=8.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                if(kapi.core.sync.SyncNamespace.isFamilyId(txn.ledgerId)) {
                    SettingsPanel(spacing=6.dp) {
                        Text("家庭账本 · 记账人：${permission.second ?: "正在核对"}",color=InkSoft,style=MaterialTheme.typography.bodyMedium)
                        if(!editable)Text("仅记账人本人可以修改、删除或恢复这笔账单。",color=InkFaint,style=MaterialTheme.typography.bodySmall)
                    }
                }
                KapiPanel(Modifier.fillMaxWidth(), prominent = true) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        if(!editable)Text(if(txn.toAccountId!=null) "账户划转" else if(direction=="INCOME") "收入" else "支出",color=InkSoft,style=MaterialTheme.typography.labelLarge)
                        else KapiSegments(labels = listOf("支出", "收入"),
                            selectedIndex = when (direction) { "EXPENSE" -> 0; "INCOME" -> 1; else -> -1 },
                            enabled = editable && !busy && !closing && txn.toAccountId == null && txn.refundOfId == null,
                            onSelect = { index ->
                                val kind = if (index == 0) "EXPENSE" else "INCOME"
                                direction = kind
                                if (categories.none { it.id == category && it.kind == kind }) category = null
                            })
                        val converted = kapi.core.llm.CurrencyConversion.decode(currencyJson)
                        val scale = LocalDensity.current.fontScale
                        val amountSize = when {
                            amount.length * scale > 18 -> 16.sp
                            amount.length * scale > 12 -> 21.sp
                            amount.length * scale > 9 -> 27.sp
                            scale > 1.4f -> 30.sp
                            else -> 36.sp
                        }
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Text("金额",style=MaterialTheme.typography.labelMedium,color=InkSoft,modifier=Modifier.weight(1f))
                            if(editable && converted==null) AppTextButton(enabled=!busy&&!closing,
                                onClick={unfocus();currencyChooser=true},modifier=Modifier.testTag("edit.currency")) {Text("外币换算")}
                            if(editable) AppTextButton(enabled=!busy&&!closing,onClick={unfocus();calculator=true},
                                modifier=Modifier.testTag("edit.calculator")) {Text("计算")}
                        }
                        Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("¥",fontSize=22.sp,color=InkSoft,modifier=Modifier.alignByBaseline())
                            BasicTextField(amount,{amount=it;currencyJson=null;error=null},Modifier.weight(1f).alignByBaseline().testTag("edit.amount"),enabled=editable&&!busy&&!closing,
                                singleLine=true,textStyle=MaterialTheme.typography.headlineLarge.copy(fontSize=amountSize,fontWeight=FontWeight.Medium,fontFeatureSettings="tnum",color=if(direction=="INCOME")IncomeGreen else Ink),
                                cursorBrush=SolidColor(Brand),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal,imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={unfocus()}))
                        }
                        if(editable && converted!=null)AppTextButton(enabled=!busy&&!closing,onClick={unfocus();currencyChooser=true},modifier=Modifier.testTag("edit.currency")) {
                            Text(converted.let {it.currency+" "+it.originalAmount+" · "+(if(it.kind=="IDENTIFIED")"币种已确认" else if(it.kind=="SETTLED")"人民币实付" else "参考换算")})
                        }
                    }
                }
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal=16.dp)) {
                        EditorChoiceRow("分类",categoryName,onClick={unfocus();choosingCategory=true},enabled=editable&&!busy&&!closing) {CategoryArtwork(chosen?.name,chosen?.icon,size=24.dp)}
                        HorizontalDivider(color=InkSoft.copy(alpha=.08f))
                        EditorChoiceRow("账户",accounts.firstOrNull {it.id==account}?.name ?: "请选择",onClick={unfocus();choosingAccount=true},enabled=editable&&!busy&&!closing) {Icon(Icons.Outlined.AccountBalanceWallet,null,tint=BrandDeep,modifier=Modifier.size(22.dp))}
                    }
                }
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal=16.dp)) {
                        EditorTextField("商户或交易对方",merchant,{merchant=it},editable&&!busy&&!closing,"edit.merchant")
                        if (suggestedStore!=null && merchant==txn.merchant && editable && !busy && !closing) {
                            AppTextButton(onClick={merchant=suggestedStore}) { Text("从备注填入 · $suggestedStore") }
                        }
                        HorizontalDivider(color=InkSoft.copy(alpha=.07f))
                        EditorTextField("交易时间",time,{time=it},editable&&!busy&&!closing,"edit.time")
                        HorizontalDivider(color=InkSoft.copy(alpha=.07f))
                        EditorTextField("备注",note,{note=it},editable&&!busy&&!closing,"edit.note",multiline=true)
                    }
                }
                error?.let {Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall)}
                onAskDelete?.takeIf {editable}?.let {AppTextButton(enabled=editable&&!busy&&!closing,onClick=it,modifier=Modifier.align(Alignment.CenterHorizontally)) {Text("删除这笔账单",color=ExpenseRed)}}
            }
            Row(Modifier.fillMaxWidth().background(kapiVisual().surface).padding(horizontal=KapiPageMargin,vertical=12.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                if (editable) KapiVisualAction(enabled = !busy && !closing, onClick = close) { Text("取消") }
                if (!editable) KapiVisualAction(enabled = !busy && !closing, onClick = close,
                    tone = KapiActionTone.Primary, modifier = Modifier.weight(1f)) { Text("关闭") }
                else KapiVisualAction(enabled = editable && !busy && !closing, tone = KapiActionTone.Primary, onClick = {
                    unfocus();busy=true;error=null;scope.launch {
                        try {
                            val minor=requireNotNull(Money.parse(amount)?.minor) {"请填写有效金额"}
                            val at=LocalDateTime.parse(time.trim(),fmt).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            vm.correctTransaction(txn.id,minor,direction,account,category,at,merchant,note,currencyJson);closing=true
                        } catch(e:kotlinx.coroutines.CancellationException) {throw e}
                          catch(e:Exception) {error=if(e is java.time.format.DateTimeParseException)"请填写有效交易时间" else e.message ?: "保存失败，请重试"}
                        finally {busy=false}
                    }
                },modifier=Modifier.weight(1f).testTag("edit.save")) {Text(if(busy)"保存中…" else "保存修改")}
            }
        }
    }
    if(calculator)AmountCalculatorSheet(amount,{calculator=false}){amount=it;currencyJson=null;calculator=false}
    if(currencyChooser)CurrencyConversionSheet(currencyJson,runCatching {LocalDateTime.parse(time.trim(),fmt).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()}.getOrDefault(txn.occurredAt),onDismiss={currencyChooser=false}) {
        currencyJson=it?.encode();it?.let {fx->amount=Money.toYuanDisplay(fx.baseAmountMinor)};currencyChooser=false
    }
    // Keep the editor mounted while choosing: returning preserves text, focus and scroll position.
    if(choosingCategory) CategorySelectionSheet(onDismiss={choosingCategory=false}) {
        CategoryPickerContent(categories.filter {it.ledgerId==txn.ledgerId},direction=="EXPENSE",category,
            onSelect={category=it.id;choosingCategory=false},onClose={choosingCategory=false},
            onEditIcon={id,icon->vm.updateCategoryIcon(id,icon)},
            onCreate={name,parentID,icon->vm.createCategory(name,direction,parentID,icon)?.let {id->CategoryEntity(id,txn.ledgerId,parentID,name,icon,direction,99)} })
    }
    if(choosingAccount) CategorySelectionSheet(onDismiss={choosingAccount=false}) {
        PageHeader("选择账户",onBack={choosingAccount=false},close=true)
        Column(Modifier.fillMaxWidth().heightIn(max=480.dp).verticalScroll(rememberScrollState()).padding(horizontal=KapiPageMargin,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            accounts.filter {it.id==txn.accountId||(!it.deleted&&!it.hidden&&it.currency=="CNY"&&it.availableIn(txn.ledgerId))}.forEach {row->
                SettingsChoiceRow(row.name,if(account==row.id)"当前账户" else "",account==row.id,{account=row.id;choosingAccount=false})
            }
        }
    }
}

@Composable private fun EditorTextField(label:String,value:String,onChange:(String)->Unit,enabled:Boolean,tag:String,multiline:Boolean=false) {
    val stacked = LocalDensity.current.fontScale >= 1.3f || tag=="edit.merchant"
    val content: @Composable (Modifier) -> Unit = { area ->
        if (!enabled) Text(value.ifBlank {"—"},color=Ink,style=MaterialTheme.typography.bodyLarge,modifier=area)
        else BasicTextField(value,onChange,area.testTag(tag).semantics {contentDescription=label},
            singleLine=!multiline,minLines=1,maxLines=if(multiline)4 else 1,
            cursorBrush=SolidColor(Brand),textStyle=MaterialTheme.typography.bodyLarge.copy(color=Ink),
            decorationBox={field -> Box { if(value.isEmpty())Text("填写$label",color=InkFaint,style=MaterialTheme.typography.bodyLarge);field() }})
    }
    val area=Modifier.fillMaxWidth().heightIn(min=64.dp).padding(vertical=14.dp)
    if (stacked) {
        Column(area, verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(label,color=InkSoft,style=MaterialTheme.typography.labelMedium)
            content(Modifier.fillMaxWidth())
        }
    } else {
        Row(area, verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(label,color=InkSoft,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.width(100.dp))
            content(Modifier.weight(1f))
        }
    }
}

@Composable private fun EditorChoiceRow(label:String,value:String,onClick:()->Unit,enabled:Boolean,art:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).glassClickable(enabled=enabled,onClick=onClick),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(38.dp).background(BrandSoft.copy(alpha=.65f),CircleShape),contentAlignment=Alignment.Center) {art()}
        Text(label,color=Ink,style=MaterialTheme.typography.bodyMedium)
        Text(value,color=InkSoft,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.End,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if(enabled)Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,tint=InkFaint,modifier=Modifier.size(18.dp))
    }
}
