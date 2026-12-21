package kapi.core.auto

/** Explicit recipient in a complete WeChat QR bill, independent of nickname decoration. */
object WechatQrCounterparty {
    // Classification guard only. OCR often drops the separator or inserts
    // whitespace. This looser signal must never qualify a recipient for booking.
    private val peerHeading = Regex("""扫(?:二维)?码付款[-－—–:：]?给""")
    fun hasPeerHeading(text:String):Boolean {
        if ('扫' !in text || '给' !in text) return false
        return peerHeading.containsMatchIn(text.filterNot { it.isWhitespace() || it=='\u200B' }) || reversePeer.containsMatchIn(text)
    }

    private val reversePeer=Regex("""(?m)^\s*给[^\n]+\n扫\s*(?:二\s*维\s*)?码\s*付\s*款\s*[-－—–:：]?\s*$""")
    private val heading = Regex("""^扫\s*(?:二\s*维\s*)?码\s*付\s*款\s*[-－—–:：]?\s*给\s*(.*)$""")
    private val qrOnly = Regex("""^扫\s*(?:二\s*维\s*)?码\s*付\s*款\s*[-－—–:：]?$""")
    private val signed = Regex("""^[-−]\s*[¥￥]?\s*\d+(?:\.\d{1,2})?$""")
    fun isLabel(value:String)=value.startsWith('扫') && (qrOnly.matches(value) || heading.matches(value))
    // Keep the row span with its recipient. A complete phrase in a remark
    // cannot supply the name for a different, damaged heading at the price.
    private data class Recipient(val name:String,val from:Int,val to:Int)
    private fun recipients(lines:List<String>):List<Recipient> = buildList {
        for ((i,line) in lines.withIndex()) {
            if(!line.startsWith('扫'))continue
            val part=heading.matchEntire(line)?.groupValues?.get(1)?.trim()
            if(!part.isNullOrEmpty())add(Recipient(part,i,i))
            if(!qrOnly.matches(line))continue
            for(step in listOf(1,-1)) {
                val next=lines.getOrNull(i+step)?.takeIf {it.startsWith("给")} ?: continue
                val name=next.drop(1).trim()
                if(name.isNotEmpty())add(Recipient(name,minOf(i,i+step),maxOf(i,i+step)))
            }
        }
    }
    fun hasConflictingRecipients(text:String)="给" in text && "扫" in text &&
        recipients(ScreenFields.collapse(text.lines())).distinctBy {it.name}.size>1
    fun read(text: String): String? {
        if("扫" !in text || "给" !in text)return null
        val lines = ScreenFields.collapse(text.lines())
        val recipients=recipients(lines)
        val price=lines.indices.singleOrNull {signed.matches(lines[it])} ?: return null
        val recipient=recipients.map {it.name}.distinct().singleOrNull() ?: return null
        if(recipients.none { it.from==price+1 || it.to==price-1 })return null
        val completeFields=TransactionTime.resolve(text,0,"EXPENSE").let {!it.requiresReview && it.paidAt!=null}
        if ((lines.none { it == "账单详情" || MerchantName.isDetailNavigationRow(it) } && !completeFields) ||
            PaymentId.ofKind(text, PaymentId.Kind.WECHAT_TXN) == null ||
            lines.none { it == "支付成功" || it.matches(Regex("^当前状态[ :：]+支付成功$")) } ||
            !text.contains("支付方式") ||
            listOf("按住说话", "发送给朋友", "选择聊天", "账单列表").any(text::contains)) return null
        return recipient.takeIf {
            it.length in 1..60 && it.any(Char::isLetter) && !isLabel(it) &&
                !MerchantName.isInterfaceLabel(it) && !MerchantName.isMetadataRow(it) && !MerchantName.isFundingValue(it) &&
                !it.contains("http", ignoreCase = true) && it.none { c -> c.isISOControl() || c in "¥￥$" } &&
                !PaymentGate.hasAmount(it) && !PaymentGate.hasStrongVerb(it)
        }
    }
}
