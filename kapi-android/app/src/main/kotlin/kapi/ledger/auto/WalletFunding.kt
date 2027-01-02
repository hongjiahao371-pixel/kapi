package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.ScreenFields
import kapi.core.auto.SubWallet
import kapi.core.auto.WechatPaymentResult
import kapi.core.io.BankScreenMatch
import kapi.core.sync.SyncNamespace
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.availableIn

/** The receipt source identifies the channel. Only a labelled field identifies the debit. */
internal object WalletFunding {
    data class Card(val issuer:String, val tail:String, val kind:String)
    private const val wx = WechatPaymentResult.PACKAGE
    private val ali = setOf(AlipayPaymentResult.PACKAGE,"com.alipay.mobile.androidclient")
    fun handles(pkg:String?) = pkg == wx || pkg in ali

    private val expense = setOf("付款方式","支付方式","付款账户","支付账户","扣款方式","扣款账户")
    private val income = setOf("退款方式","退回方式","收款方式","收款账户","到账账户")
    private val field = Regex("""^(付款方式|支付方式|付款账户|支付账户|扣款方式|扣款账户|退款方式|退回方式|收款方式|收款账户|到账账户)(?:[\s:：]+(.*))?$""")
    private val cardField = Regex("""([一-鿿]{2,16}?)(?:银联)?(储蓄卡|借记卡|信用卡|贷记卡)(?:\((?:尾号)?\**(\d{4})\)|\[(\d{4})]|(?:尾号)?\**(\d{4}))""")
    private fun clean(s:String):String {
        val text=buildString {
            for (c in s) when {
                c.isWhitespace() -> continue
                c in '０'..'９' -> append('0'+(c-'０'))
                c=='（' -> append('(')
                c=='）' -> append(')')
                c=='＊' -> append('*')
                else -> append(c)
            }
        }.trimEnd('>', '›', '〉', '＞')
        return SubWallet.normalizeOcrPaymentMethod(text.removeSuffix("查看扣款顺序").trimEnd('>', '›', '〉', '＞')).orEmpty()
    }

    private fun parseCard(method:String):Card? {
        val parts=cardField.matchEntire(method)?.groupValues ?: return null
        val issuer=BankScreenMatch.exactIssuer(parts[1]) ?: return null
        val kind=BankScreenMatch.cardKind(parts[2]) ?: return null
        return Card(issuer,parts.drop(3).single {it.isNotEmpty()},kind)
    }

    private fun wallet(method:String,pkg:String?):Pair<String,String>? = when(method) {
        "零钱","零钱通","微信零钱","微信零钱通" -> ("A4" to "微信").takeIf {pkg==null || pkg==wx}
        "余额","账户余额","余额宝","支付宝余额","支付宝账户余额","支付宝余额宝" ->
            ("A3" to "支付宝").takeIf {pkg==null || pkg in ali}
        "花呗","花呗额度","花呗分期" -> ("A10" to "花呗").takeIf {pkg==null || pkg in ali}
        "现金" -> ("A1" to "现金").takeIf {pkg==null}
        "白条","京东白条" -> ("A11" to "京东白条").takeIf {pkg==null}
        "存钱罐" -> ("A8" to "存钱罐").takeIf {pkg==null}
        else -> null
    }

    // Split payments can render a separate method without a '+' or a suffix.
    // Accept only a whole funding row here, never text from a note or product label.
    private val legAmount=Regex("""[¥￥]?\d+(?:,\d{3})*(?:\.\d{1,2})?元?$""")
    private fun fundingRow(value:String):Boolean {
        if(ScreenFields.FIELD_LABELS.any {value.startsWith(it)}) return false
        fun methodOnly(v:String):Boolean = wallet(v,null)!=null || parseCard(v)!=null ||
            v in setOf("储蓄卡","借记卡","信用卡","贷记卡","银行卡") ||
            listOf("储蓄卡","借记卡","信用卡","贷记卡").any { suffix ->
                v.endsWith(suffix) && BankScreenMatch.exactIssuer(v.removeSuffix(suffix))!=null
            }
        if(methodOnly(value)) return true
        val withoutAmount=value.replace(legAmount,"")
        return withoutAmount!=value && methodOnly(withoutAmount)
    }

    /** Conflicting labels, mixed funding and truncated card details must never select a default. */
    fun method(text:String,pkg:String?,direction:String?=null):String? {
        val lines=ScreenFields.collapse(text.lines())
        if(lines.any {it.startsWith("组合支付") || it.startsWith("混合支付") || it.startsWith("组合付款")}) return null
        val order=ScreenFields.orientation(lines)
        val labels=when(direction) {
            "INCOME" -> income
            "EXPENSE" -> expense
            null -> expense + income
            else -> return null
        }
        var found:String?=null
        for ((i,line) in lines.withIndex()) {
            val m=field.matchEntire(line) ?: continue
            if(m.groupValues[1] !in labels) continue
            val inline=m.groupValues[2]
            val value=if (inline.isNotBlank()) clean(inline) else {
                val offsets=when(order) {
                    ScreenFields.Orientation.VALUE_BEFORE_LABEL -> listOf(-1)
                    ScreenFields.Orientation.VALUE_AFTER_LABEL -> listOf(1)
                    null -> listOf(-1,1)
                }
                val nearby=offsets.mapNotNull {lines.getOrNull(i+it)}.filter(ScreenFields::isUsableValue).map(::clean).distinct()
                if(nearby.count(::fundingRow)>1) return null
                nearby.singleOrNull() ?: nearby.singleOrNull {wallet(it,pkg)!=null || parseCard(it)!=null} ?: return null
            }
            // OCR can split a second funding leg into a separate row.
            val step=if(inline.isNotBlank()) 1 else if(order==ScreenFields.Orientation.VALUE_BEFORE_LABEL ||
                lines.getOrNull(i-1)?.let(::clean)==value) -2 else 2
            val continuation=lines.getOrNull(i+step)?.let(::clean)
            if(continuation!=null && (continuation.startsWith("+") || continuation.startsWith("＋") ||
                continuation.startsWith("另付") || fundingRow(continuation))) return null
            if(value.isBlank() || found!=null && found!=value) return null
            found=value
        }
        return found
    }

    fun card(text:String,pkg:String?,direction:String?=null):Card? =
        method(text,pkg,direction)?.let(::parseCard)

    // A default wallet also has kind DEBIT. Exclude those reserved wallet rows
    // from the count, but count every other available debit (even a custom name).
    private val reserved=setOf("A1","A3","A4") + SubWallet.ACCOUNT_IDS
    private fun localId(id:String)=if(SyncNamespace.isFamilyId(id)) id.substringAfterLast(':') else id
    fun reservedWallet(id:String)=localId(id) in reserved
    // A renamed wallet may retain a custom nickname, but never bind it as a
    // different bank or wallet merely because the immutable seed ID survived.
    private fun consistentWallet(a:AccountEntity,base:String):Boolean {
        if(reservedWallet(a.id) && localId(a.id)!=base) return false
        val label=clean(a.name)
        val explicit=wallet(label,null)?.first ?: SubWallet.platformAccount(label)
        if(explicit!=null) return explicit==base
        return BankScreenMatch.issuer(label)==null &&
            listOf("银行卡","储蓄卡","借记卡","信用卡","贷记卡").none {it in label} &&
            !(base=="A4" && "支付宝" in label || base=="A3" && "微信" in label)
    }
    private val simpleDebit=Regex("""([一-鿿]{2,16}?)?(储蓄卡|借记卡)""")
    private fun genericDebit(accounts:List<AccountEntity>,ledger:String):String? =
        accounts.singleOrNull { a ->
            !reservedWallet(a.id) && a.kind=="DEBIT" && a.currency=="CNY" && !a.deleted && !a.hidden && a.availableIn(ledger)
        }?.takeIf {it.name.trim() in setOf("银行卡","储蓄卡","借记卡")}?.id

    fun match(accounts:List<AccountEntity>,ledger:String,method:String?,pkg:String?):String? {
        if(method.isNullOrBlank()) return null
        parseCard(method)?.let {
            BankCrossSource.matchingAccount(accounts,ledger,it.issuer,it.tail,it.kind)?.let { id -> return id }
            if (it.kind!="DEBIT" || BankScreenMatch.knownIssuer(it.issuer)==null) return null
            return genericDebit(accounts,ledger)
        }
        simpleDebit.matchEntire(method)?.let {
            val issuer=it.groupValues[1]
            if (issuer.isNotEmpty() && BankScreenMatch.knownIssuer(issuer)==null) return null
            return genericDebit(accounts,ledger)
        }
        val (base,name)=wallet(method,pkg) ?: return null
        val scoped=if(SyncNamespace.isFamilyId(ledger)) ledger.substringBeforeLast(':')+":"+base else base
        fun usable(a:AccountEntity)=!a.deleted && !a.hidden && a.availableIn(ledger) && a.currency=="CNY" && consistentWallet(a,base)
        val primary=accounts.firstOrNull {it.id==scoped}
        if(primary!=null) return primary.takeIf(::usable)?.id
        return accounts.singleOrNull {it.name==name && usable(it)}?.id
    }
}
