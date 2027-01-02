package kapi.core.auto

import kapi.core.llm.LocalTextParser
import kapi.core.llm.ScreenshotBillParser

/** Screenshot fallback needs independent page evidence; a wallet package alone is insufficient. */
object WalletOcrPolicy {
    // Internal profile, never an Activity guessed from package name. The service
    // supplies it only for an active, empty, invisible native accessibility root.
    const val OPAQUE_NATIVE_RECOVERY = "guizhang:opaque-wechat-native"
    const val OPAQUE_ALIPAY_RECOVERY = "guizhang:opaque-alipay-native"

    private val tabSpace=Regex("\\s+")
    private val signedPrice=Regex("^[+-]\\s*(?:[¥￥]\\s*)?\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?\\s*元?$")

    fun recoveredActivity(pkg: String, activity: String, opaqueRoot: Boolean): String =
        if (pkg == WechatPaymentResult.PACKAGE && opaqueRoot &&
            (activity.isBlank() || activity.substringAfterLast('.') == "LauncherUI"))
            OPAQUE_NATIVE_RECOVERY
        else if(pkg==AlipayPaymentResult.PACKAGE && opaqueRoot && activity.isBlank())
            OPAQUE_ALIPAY_RECOVERY else activity
    fun sameNativePage(previous: String?, pkg: String, visit: String?): Boolean = visit != null &&
        previous?.startsWith("$pkg/") == true && previous.endsWith("/native/$visit")
    val packages = WalletPaymentCompletion.packages + UnionPayReceipt.PACKAGE
    // Complete bank statement fields are stronger than another screen capture;
    // UnionPay keeps local OCR as a bounded fallback rather than forcing pixels.
    fun preferPixels(pkg:String,userPreference:Boolean):Boolean = userPreference && pkg in WalletPaymentCompletion.packages
    private val titles = setOf("账单详情", "交易详情", "转账详情", "退款详情", "红包详情", "收款详情", "全部账单")
    private val excluded = listOf("ImageGallery", "ImagePreview", "Chatting", "LauncherUI", "SelectConversation", "Photo", "Album")
    // The real 8.0.78 merchant receipt also runs in this new native container with
    // an empty accessibility root. It may get a bounded pixel preflight; only the
    // complete receipt structure may pass accepted(), never the container by itself.
    private val nativeWechat = setOf("WalletPayUI", "WalletPayResultUI", "WalletOrderInfoUI", "WalletOrderInfoNewUI", "WalletTransferUI", "RemittanceDetailUI", "RemittanceDetailUIFragment", "RemittanceResultNewUI", "LuckyMoneyDetailUI", "LuckyMoneyBusiDetailUI", "LuckyMoneyReceiveUI")
    private val fields = listOf("付款商家", "付款单号", "当前状态", "交易状态", "支付时间", "付款时间", "转账时间", "创建时间", "收款时间", "领取时间", "退款时间", "退款成功时间", "支付方式", "付款方式", "收款方式", "退款方式", "交易单号", "转账单号", "交易号", "收款方", "付款方", "对方账户", "转账备注", "红包说明")
    private val nonPayment = listOf("按住说话", "更多功能按钮", "选择聊天", "选择联系人", "添加到通讯录", "搜索聊天记录", "发送给朋友", "账单列表", "筛选", "月支出", "总资产", "可用余额")

    private fun merchantTransactionTab(lines:List<String>):Boolean {
        val tab=lines.indexOf("交易详情")
        if(tab<=0)return false
        val profile=lines.take(tab)
        if(profile.size>12)return false
        val chrome=profile.flatMap {it.split(tabSpace)}.toSet()
        return listOf("服务","会员","小程序").all(chrome::contains) ||
            (profile.any {it.contains("小程序")} && profile.any {it.contains("喜欢")})
    }
    private fun merchantProfileReceipt(pkg:String,text:String,checks:FrameChecks):Boolean {
        if(pkg!=WechatPaymentResult.PACKAGE)return false
        val lines=ScreenFields.collapse(text.lines())
        if(!merchantTransactionTab(lines) || fields.count(text::contains)<3)return false
        val status=ScreenFields.valueNear(lines,"当前状态",ScreenFields.orientation(lines))
        if(!lines.any(PaymentGate::isSettledStatusLine) && status?.let(PaymentGate::isSettledStatusLine)!=true)return false
        if(!isReadable(checks.evidence(text)))return false
        val parsed=LocalTextParser.parse(text,0) ?: return false
        val name=parsed.merchant ?: return false
        val time=TransactionTime.resolve(text,0,parsed.direction.name)
        return !time.requiresReview && (time.paidAt!=null || time.refundAt!=null) &&
            lines.count {signedPrice.matches(it)}==1 &&
            lines.take(lines.indexOf("交易详情")).any {it==name || it.startsWith("$name ")}
    }
    private fun opaqueMerchantWindow(pkg:String,activity:String,text:String):Boolean =
        pkg==WechatPaymentResult.PACKAGE && activity=="com.tencent.mm.plugin.appbrand.ui.AppBrandPluginUI" && text.isBlank()

    /** Some builds report LauncherUI while this merchant tab owns an opaque root.
     * The merchant order is corroboration only, never an authoritative dedup key. */
    private fun opaqueMerchantReceipt(pkg:String,receipt:String,checks:FrameChecks):Boolean {
        if(!merchantProfileReceipt(pkg,receipt,checks))return false
        val lines=ScreenFields.collapse(receipt.lines())
        val paymentMethod=ScreenFields.valueNear(lines,"支付方式",ScreenFields.orientation(lines))
            ?: ScreenFields.valueNear(lines,"付款方式",ScreenFields.orientation(lines))
        if(paymentMethod.isNullOrBlank())return false
        val label=Regex("^(?:商品\\s+)?商[户戶]单号(?:[ ：:]+([A-Za-z0-9]{12,80}))?$")
        return lines.indices.any { i ->
            val match=label.matchEntire(lines[i]) ?: return@any false
            val value=match.groupValues[1].ifBlank {lines.getOrNull(i+1).orEmpty()}
            value.matches(Regex("[A-Za-z0-9]{12,80}")) && value.any(Char::isDigit)
        }
    }

    // The WeChat applet often paints only its profile before the receipt.
    // Spend the remaining normal probe at the next allowed slot, never on a
    // list, login, price, chat or a foreground that changed after capture.
    fun partialMerchantPage(pkg:String,activity:String,opaque:Boolean,text:String,reason:ReceiptEvidence.Reason):Boolean {
        if(!opaque || !opaqueMerchantWindow(pkg,activity,"") ||
            reason!=ReceiptEvidence.Reason.AMOUNT_UNVERIFIED || text.length !in 8..160 ||
            nonPayment.any(text::contains) || PaymentGate.authenticationPending(text) ||
            PaymentGate.hasAmount(text) || PaymentPageIdentity.isKnownNonDetail(text)) return false
        val compact=text.filterNot {it.isWhitespace()}
        return "交易详情" in compact ||
            ("小程序" in compact && ("喜欢" in compact || ("会员" in compact && "服务" in compact)))
    }

    /** Explicit navigation can start another bounded read in a reused empty window. */
    fun rearmOnNavigation(pkg:String,activity:String,opaqueNativeRoot:Boolean):Boolean =
        pkg==WechatPaymentResult.PACKAGE && (activity in setOf(
            "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI",
            "com.tencent.mm.plugin.appbrand.ui.AppBrandPluginUI") ||
            (activity==OPAQUE_NATIVE_RECOVERY && opaqueNativeRoot))

    // Some WeChat builds expose no receipt nodes in this shared container.
    // Permit a bounded local pixel preflight, then require a complete identified
    // detail in acceptedForWindow; this never authorizes a prompt on its own.
    private fun opaqueWechatWebView(pkg: String, activity: String, text: String): Boolean =
        pkg == WechatPaymentResult.PACKAGE &&
            activity == "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI" && text.isBlank()
    private fun opaqueAlipayWebView(pkg:String,activity:String,text:String):Boolean =
        pkg==AlipayPaymentResult.PACKAGE && text.isBlank() && activity in setOf(
            "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity",
            "com.alipay.mobile.nebulacore.ui.H5Activity",
            "com.alipay.mobile.nebulacore.ui.H5TransActivity")

    fun candidate(pkg: String, activity: String, text: String, preferScreenshot: Boolean = false): Boolean {
        if(pkg==UnionPayReceipt.PACKAGE)return !PaymentGate.authenticationPending(text) &&
            (preferScreenshot || !readable(pkg,text)) && UnionPayReceipt.candidate(text)
        if (PaymentGate.authenticationPending(text) || pkg !in packages || excluded.any { activity.contains(it) } || nonPayment.any(text::contains)) return false
        if (PaymentPageIdentity.isStatementNavigation(pkg,activity,text)) return false
        if (!preferScreenshot && readable(pkg, text)) return false
        val lines = text.lines().map(String::trim).filter(String::isNotBlank)
        val peer=pkg==WechatPaymentResult.PACKAGE && PeerPaymentReceipt.read(text)!=null
        val structural = WalletPaymentCompletion.read(pkg,text)!=null || peer || lines.take(8).any { it in titles } || fields.count(text::contains) >= 2 ||
            (lines.take(8).any { it in setOf("支付成功", "付款成功", "支付完成", "转账成功") } && lines.any { it == "完成" })
        val nativeContainer = activity.substringAfterLast('.')
        return structural || opaqueWechatWebView(pkg, activity, text) || opaqueAlipayWebView(pkg,activity,text) || opaqueMerchantWindow(pkg,activity,text) ||
            (pkg == WechatPaymentResult.PACKAGE && activity == OPAQUE_NATIVE_RECOVERY && text.isBlank()) ||
            (pkg == AlipayPaymentResult.PACKAGE && activity == OPAQUE_ALIPAY_RECOVERY && text.isBlank()) ||
            (pkg == WechatPaymentResult.PACKAGE && (nativeContainer in nativeWechat ||
            (nativeContainer == "UIPageFragmentActivity" && lines.isEmpty()))) ||
            (pkg == AlipayPaymentResult.PACKAGE && activity == "com.alipay.android.msp.ui.views.MspContainerActivity" && lines.isEmpty())
    }

    private val statementMonth = Regex("""20\d{2}年(?:0?[1-9]|1[0-2])月""")
    private val statementDay = Regex("""(?:0?[1-9]|1[0-2])月(?:0?[1-9]|[12]\d|3[01])日""")
    private val statementConflict = listOf(
        "详情", "详惰", "单号", "商户全称", "商品说明", "交易时间", "到账时间",
        "支付金额", "实付", "实际支付", "商品信息", "支付凭证", "收款商户", "交易金额",
        "扣款时间", "支付状态", "支付结果", "付款结果", "已到账", "待收款", "加载", "请稍候",
        "密码", "验证码", "核对", "处理中", "身份验证", "交易凭证", "本服务由财付通提供"
    )

    /** Skip only a second resolution of this same frame, never a new capture.
     * A statement behind a transitioning detail may still have its whole header. */
    fun isClearWechatStatement(pkg:String, text:String):Boolean {
        if(pkg!=WechatPaymentResult.PACKAGE || text.length>8_000 || "筛选" !in text) return false
        val compact=text.filterNot(Char::isWhitespace)
        val top=compact.take(120)
        if("筛选交易" !in top || ("查找交易" !in top && "收支统计" !in top) ||
            !statementMonth.containsMatchIn(top) || "支出" !in top || "收入" !in top) return false
        if(fields.any(compact::contains) || statementConflict.any(compact::contains) ||
            PaymentGate.hasStrongVerb(compact) || PaymentGate.authenticationPending(compact)) return false
        return statementDay.findAll(compact).take(2).count()==2 &&
            PaymentPageIdentity.isKnownNonDetail(text) && accepted(pkg,text)==null
    }

    /** A last bounded loading probe cannot be granted to prices, errors or other pages. */
    fun loadingFrame(text:String):Boolean {
        val clean=ScreenshotBillParser.normalize(kapi.core.llm.ReceiptOcrScript.normalize(text))
        if(PaymentGate.authenticationPending(clean) || nonPayment.any(clean::contains) ||
            listOf("网络异常","网络错误","加载失败","无法加载","聊天记录").any(clean::contains) || PaymentGate.hasAmount(clean))return false
        val lines=clean.lines().map {it.trim().trim('|','｜')}.filter(String::isNotBlank)
        val chrome=setOf("X","x","×","╳","く","<","返回","关闭","加载中","加载中…","加载中...","正在加载","正在加载…","正在加载...","请稍候",
            "账单详情","交易详情","转账详情","退款详情","红包详情","收款详情","服务","会员","主页","小程序","前往小程序")
        if(lines.all {it in chrome})return true
        // A merchant header may paint before the selected transaction tab. Allow
        // only one short name beside known receipt chrome, never an arbitrary app.
        val named=lines.filterNot {it in chrome}
        return lines.any {it in titles} && named.size==1 && named.single().length in 2..30 &&
            named.single().all {it.isLetter() || it=='·' || it==' '}
    }

    /** One extra early probe for an opaque native window that painted only its
     * merchant header. This never grants the longer loading retries or a payment. */
    fun sparseHeaderFrame(text:String):Boolean {
        val clean=kapi.core.llm.ReceiptOcrScript.normalize(text).trim()
        if(clean.length !in 2..18 || clean.lines().size!=1 ||
            PaymentGate.authenticationPending(clean) || PaymentGate.hasAmount(clean) || nonPayment.any(clean::contains) ||
            listOf("失败","异常","错误","密码","验证码","聊天","联系人","朋友圈").any(clean::contains))return false
        return clean.count {it in '\u4e00'..'\u9fff'}>=2 && clean.all {it.isLetter() || it=='·' || it==' '}
    }

    // One fresh capture, one package. The OCR worker populates this before its
    // caller resumes. No window decision is cached, even on a pixel cache hit.
    class FrameChecks(val pkg:String) {
        private val receipts=mutableMapOf<String,String?>()
        fun acceptedText(raw:String):String? {
            if (receipts.containsKey(raw)) return receipts[raw]
            return accepted(pkg,raw,this).also { receipts[raw]=it }
        }
        private val seen=mutableMapOf<String,ReceiptEvidence.Assessment>()
        fun evidence(text:String)=seen.getOrPut(text) { ReceiptEvidence.evaluate(pkg,text) }
    }

    fun readable(pkg: String, text: String) = isReadable(ReceiptEvidence.evaluate(pkg,text))

    private fun isReadable(evidence:ReceiptEvidence.Assessment):Boolean {
        return evidence.canPrompt && evidence.fact(ReceiptEvidence.Field.MERCHANT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            ReceiptEvidence.Field.PAYMENT_TIME !in evidence.reviewFields
    }

    /** Complete bill evidence can be reviewed even when its counterparty is unreadable.
     * A price, short success caption or quoted chat is never sufficient. */
    fun reviewableDetail(pkg: String, text: String): Boolean {
        return ReceiptEvidence.evaluate(pkg,text).let {it.canPrompt && it.strictDetailProof}
    }

    /** OCR is stricter than notification text. Never promote a price or a success caption alone. */
    fun accepted(pkg: String, text: String): String? = accepted(pkg,text,FrameChecks(pkg))

    // Repair the field label only. A similarly spelled shop name, product, note or
    // chat line must not supply the missing payee in a collapsed Alipay WebView.
    private val damagedPayee = Regex("""^[|丨 ]*收款[万方][全金]称[ :：]+(.+)$""")
    private fun alipayReceiptLabels(rows: List<String>): List<String> {
        if (rows.size !in 9..120 || rows.first() != "账单详情" ||
            rows.any { it.startsWith("收款方全称") || it.startsWith("对方账户") } ||
            rows.count { it=="交易成功" || it=="自动扣款成功" }!=1 ||
            rows.none { it.startsWith("账单分类") }) return rows
        val row=rows.indexOfFirst { damagedPayee.matches(it) }
        if (row<4 || rows.drop(row+1).any { damagedPayee.matches(it) }) return rows
        val value=damagedPayee.matchEntire(rows[row])!!.groupValues[1].trim()
        if (!ScreenFields.isUsableValue(value) || value.none { it.isLetter() } ||
            value.length>80 || MerchantName.isInterfaceLabel(value)) return rows
        val before=rows.subList(0,row)
        val paid=before.indexOfFirst { it.startsWith("支付时间") || it.startsWith("付款时间") }
        val method=before.indexOfFirst { it.startsWith("付款方式") || it.startsWith("支付方式") }
        val product=before.indexOfFirst { it.startsWith("商品说明") }
        if (paid<=0 || method<=paid || product<=method ||
            before.none { it.startsWith("-") && signedPrice.matches(it) } ||
            rows.drop(row+1).none { it.startsWith("账单管理") }) return rows
        return rows.toMutableList().apply { set(row,"收款方全称 $value") }
    }

    private val paymentRow = Regex("""(付款方式|支付方式)[ :：]+(.+)""")
    private fun repairAlipayPaymentRows(rows: List<String>) = rows.mapIndexed { index, row ->
        val inline = paymentRow.matchEntire(row)
        val previous = rows.getOrNull(index - 1)
        val value = when {
            inline != null -> inline.groupValues[2]
            previous == "付款方式" || previous == "支付方式" -> row
            else -> return@mapIndexed row
        }
        val repaired = SubWallet.normalizeOcrPaymentMethod(value)
        when {
            repaired == null || repaired == value -> row
            inline != null -> "${inline.groupValues[1]} $repaired"
            else -> repaired
        }
    }

    // Only a reconciled, single debit can repair a damaged discount header.
    // A caption, an unmatched reduction or a second price must still fail.
    private fun reconciledDiscount(rows:List<String>):List<String> {
        if (rows.size !in 10..120 || rows.first()!="账单详情" ||
            !rows[2].startsWith("-") || !signedPrice.matches(rows[2]) ||
            rows[3] !in setOf("交易成功","交易戍功","交易戌功") ||
            !(rows[4].startsWith("订单全颜 ") || rows[4].startsWith("订单金额 ")) ||
            rows.none { it.startsWith("账单管理") } || rows.none { it.startsWith("账单分类") }) return rows
        val corrected=rows.toMutableList()
        corrected[3]="交易成功"
        corrected[4]=rows[4].replaceFirst("订单全颜","订单金额")
        // A decorative navigation glyph at the end of the annual report link
        // must not act as a foreign currency sign on the payment.
        for (i in rows.indices) if (rows[i].matches(Regex("""账单管理\s+\d{4}年度总结来了\$>"""))) {
            corrected[i]="账单管理"
        }
        val text=corrected.joinToString("\n")
        if (PaymentGate.hardBoundaryProblem(text)!=null) return rows
        val proof=ReceiptAmountBreakdown.read(text) ?: return rows
        if (proof.adjustmentsMinor.isEmpty())return rows
        return corrected
    }

    // Two nearly identical long company strings within one receipt are
    // independent OCR reads. Never "correct" the title from the product.
    private fun inconsistentCompany(rows:List<String>):Boolean {
        val heading=rows.getOrNull(1) ?: return false
        val end="有限公司"
        if (end !in heading || rows.first()!="账单详情") return false
        val product=rows.singleOrNull { it.startsWith("商品说明 ") }?.substringAfter(' ') ?: return false
        if (end !in product) return false
        val a=MerchantConsensus.key(heading.substringBefore(end))
        val b=MerchantConsensus.key(product.substringBefore(end))
        if (a.length !in 6..40 || a.length!=b.length) return false
        if (a.indices.count { a[it]!=b[it] }==1) return true
        // The same short brand may appear three times, including the
        // parenthesized shop at the end of the product description.
        if (a!=b || '(' !in a) return false
        val brand=a.substringBefore('(')
        val branch=MerchantConsensus.key(product.substringAfter(end))
        if (brand.length !in 2..8 || !branch.startsWith('(') || !branch.contains("店")) return false
        val display=branch.drop(1).take(brand.length)
        return display.length==brand.length && brand.indices.count { brand[it]!=display[it] }==1
    }

    private fun accepted(pkg:String,text:String,checks:FrameChecks):String? {
        if(pkg==UnionPayReceipt.PACKAGE)return UnionPayReceipt.read(
            ScreenshotBillParser.normalize(kapi.core.llm.ReceiptOcrScript.normalize(text)))?.text
        if (PaymentGate.authenticationPending(text) || pkg !in packages || text.length > 8_000 || nonPayment.any(text::contains)) return null
        val prepared = kapi.core.llm.ReceiptOcrScript.normalize(text).lines().joinToString("\n") { line ->
            when {
                // Known field glyph errors. Keep all amounts, names and account digits intact.
                pkg==AlipayPaymentResult.PACKAGE && line.trim().startsWith("订单金颜 ") ->
                    line.replaceFirst("订单金颜", "订单金额")
                line.trim().startsWith("收款方金称 ") -> line.replaceFirst("收款方金称", "收款方全称")
                line.trim() == "交易详惰" -> "交易详情"
                pkg==AlipayPaymentResult.PACKAGE && line.trim().matches(Regex("[く<〈‹] *账单详[情惰]")) -> "账单详情"
                else -> line
            }
        }
        if(PaymentGate.authenticationPending(prepared) || nonPayment.any(prepared::contains))return null
        val clean = ScreenshotBillParser.normalize(prepared).let { value ->
            ScreenshotBillParser.normalizeMobilityProduct(value)
        }
        // Display capture on API 30-33 includes the status bar. Remove only a
        // clock row immediately above a recognized receipt heading; no arbitrary
        // preamble (chat, gallery or a second receipt) may be discarded.
        val normalizedLines = ScreenFields.collapse(clean.lines()).let {
            if (pkg==AlipayPaymentResult.PACKAGE) ReceiptAmountBreakdown.recoverDetailHeader(repairAlipayPaymentRows(it)) else it
        }
        val statusClock = Regex("^\\d{1,2}:\\d{2}(?:\\s+(?i:[o〇◯○k]|[345]g|sg|g|lte|wifi|[\\p{P}\\p{S}]|\\s){1,24})?$")
        val body = if(normalizedLines.size > 1 && statusClock.matches(normalizedLines[0]) && normalizedLines[1] in titles)
            normalizedLines.drop(1) else normalizedLines
        val lines = if (pkg==AlipayPaymentResult.PACKAGE) alipayReceiptLabels(reconciledDiscount(body)) else body
        val receiptText=lines.joinToString("\n")
        AlipayCollectionReceipt.read(pkg,receiptText)?.let { credit ->
            return credit.text.takeIf { checks.evidence(it).canPrompt }
        }
        AlipayRefundReceipt.canonical(pkg,receiptText)?.let {return it.takeIf { checks.evidence(it).canPrompt }}
        if(WalletReceiptRecognition.status(pkg,lines).blocked)return null
        if(ForeignReceipt.read(receiptText)?.candidates?.contains("CNY")==false)return receiptText
        val native = if (pkg == WechatPaymentResult.PACKAGE)
            WalletRefundReceipt.read(receiptText)?.text ?: PeerPaymentReceipt.read(receiptText)?.text ?: WalletPaymentCompletion.read(pkg,receiptText,allowOcrRepair=true)?.canonicalText
        else WalletPaymentCompletion.read(pkg,receiptText,allowOcrRepair=true)?.canonicalText ?: alipayOcrReceipt(lines)
        // OCR row grouping joins Alipay's left title and right navigation label.
        // Accept only this exact header, retaining the complete field and payment gates.
        val header = lines.firstOrNull { it !in setOf("返回", "关闭") }
        // Merchant profile chrome can precede an embedded transaction tab. A
        // title anywhere is insufficient: require independently readable, paid
        // single-receipt fields before admitting that alternative heading.
        val detail = native == null && (fields.count(receiptText::contains) >= 3 || AlipayEscrow.paid(pkg,lines)) &&
            (header in titles || header?.matches(Regex("账单详情\\s+全部账单")) == true ||
                PaymentId.authoritative(receiptText) != null || merchantProfileReceipt(pkg,receiptText,checks))
        if (native == null && !detail) return null
        // Share the screenshot heading parser rather than prefer a legal company over the
        // visible store. All source fields, including IDs and timestamps, remain intact.
        val merchant = if (native == null) ScreenshotBillParser.parse(receiptText)?.let { parsed ->
            val amount=parsed.best?.amountMinor ?: return@let null
            parsed.merchant?.takeIf { it==WechatQrCounterparty.read(receiptText) ||
                it==ScreenshotBillParser.verifiedHeading(receiptText,amount) }
        } else null
        // Preserve the original title/amount adjacency even when the wallet omits
        // the navigation bar. A copied title must never split those two rows.
        val normalized = when {
            native != null -> native
            merchant.isNullOrBlank() -> receiptText
            lines.firstOrNull()==merchant -> "商户全称：$merchant\n$receiptText"
            else -> lines.first()+"\n商户全称：$merchant\n"+lines.drop(1).joinToString("\n")
        }
        val repairedStatus=pkg==AlipayPaymentResult.PACKAGE && body.getOrNull(3) in setOf("交易戍功","交易戌功") &&
            lines.getOrNull(3)=="交易成功"
        val checked=if(repairedStatus) normalized+"\n"+ReceiptEvidence.STATUS_REVIEW_TAG else normalized
        return MerchantConsensus.carryReview(checked,MerchantConsensus.OCR_REVIEW in lines ||
            (pkg==AlipayPaymentResult.PACKAGE && inconsistentCompany(lines))).takeIf { checks.evidence(it).canPrompt }
    }

    data class FrameDecision(val text:String?,val evidence:ReceiptEvidence.Assessment,val reason:ReceiptEvidence.Reason) {
        val accepted get()=text!=null
    }
    fun inspectForWindow(pkg:String,activity:String,nodeText:String,ocrText:String,opaqueNativeRoot:Boolean=false,
                         checks:FrameChecks=FrameChecks(pkg)):FrameDecision {
        require(checks.pkg==pkg)
        val text=acceptedForWindow(pkg,activity,nodeText,ocrText,opaqueNativeRoot,checks)
        val evidence=checks.evidence(text ?: ocrText)
        val conflict=ReceiptEvidence.conflict(checks.evidence(nodeText),evidence)
        // A parseable quotation in a gallery/shared container is still the wrong page.
        return FrameDecision(text,evidence,conflict ?: if(text==null && evidence.canPrompt)ReceiptEvidence.Reason.WRONG_PAGE else evidence.reason)
    }

    fun acceptedForWindow(pkg: String, activity: String, nodeText: String, ocrText: String, opaqueNativeRoot:Boolean=false): String? =
        acceptedForWindow(pkg,activity,nodeText,ocrText,opaqueNativeRoot,FrameChecks(pkg))

    /** Identity only. A creation timestamp is never evidence of the settlement
     * time, and a masked payer must still go through the review screen. */
    fun collectionSection(pkg:String?,text:String):String? {
        val normalized=ReceiptEvidence.normalize(text)
        val credit=AlipayCollectionReceipt.read(pkg,normalized) ?: return null
        if(PaymentId.importIdentity(normalized)!=null)return null
        return credit.text.lines().take(7).joinToString("\n")
    }

    // For a collapsed Alipay detail with no order number, require one visible
    // settlement, a counterparty and a category. A subscription management
    // screen alone (or a date of creation) cannot prove that a debit took place.
    private fun completeAlipayLayout(receipt:String,evidence:ReceiptEvidence.Assessment):Boolean {
        if(!receipt.startsWith("账单详情\n"))return false
        val lines=receipt.lines()
        if (AlipayEscrow.paid(evidence.packageName,lines) && evidence.parsed?.direction==kapi.core.llm.Direction.EXPENSE &&
            lines.any { it.startsWith("账单管理") }) return true
        if(lines.none { it.startsWith("账单分类") })return false
        if(lines.any { it.startsWith("缴费说明") } && evidence.time?.malformed==false &&
            evidence.parsed?.direction==kapi.core.llm.Direction.EXPENSE &&
            evidence.fact(ReceiptEvidence.Field.MERCHANT).confidence==ReceiptEvidence.Confidence.VERIFIED) {
            val bill=ReceiptAmountBreakdown.read(receipt)
            if(bill?.utilityHeading!=null && bill.utilityHeading==evidence.parsed.merchant &&
                bill.paidMinor==evidence.parsed.best?.amountMinor &&
                lines.any { it.startsWith("账单管理") } && lines.any { it.startsWith("户号") })return true
        }
        if(lines.count { signedPrice.matches(it) }!=1)return false
        val status=lines.singleOrNull { it=="交易成功" || it=="自动扣款成功" } ?: return false
        if(status=="交易成功" && evidence.parsed?.direction==kapi.core.llm.Direction.INCOME &&
            evidence.requiresReview && AlipayCollectionReceipt.read(evidence.packageName,receipt)!=null)return true
        if(status=="交易成功") {
            if (lines.any { it.startsWith("收款方全称") || it.startsWith("对方账户") }) return true
            if (evidence.parsed?.direction!=kapi.core.llm.Direction.EXPENSE ||
                lines.none { it.startsWith("账单管理") } || lines.none { it.startsWith("-") && signedPrice.matches(it) }) return false
            val title=lines.getOrNull(lines.indexOf(status)-2) ?: return false
            if (title!=evidence.parsed.merchant || !MerchantConsensus.specific(title)) return false
            if (evidence.time?.source=="PAYMENT" && lines.any { it.startsWith("商品说明") } &&
                lines.any { it.startsWith("收单机构") } && lines.any { it.startsWith("清算机构") }) {
                val order=ReceiptAmountBreakdown.read(receipt) ?: return false
                return order.adjustmentsMinor.isNotEmpty() && order.paidMinor==evidence.parsed.best?.amountMinor
            }
            // Collapsed automatic debit: the displayed creation time is not
            // evidence of payment time. Only offer individual review.
            return evidence.requiresReview && ReceiptEvidence.Field.PAYMENT_TIME in evidence.reviewFields &&
                evidence.time?.source=="CREATION" && evidence.time.malformed==false &&
                lines.count { it.startsWith("创建时间") }==1 &&
                evidence.fact(ReceiptEvidence.Field.MERCHANT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
                title.endsWith("有限公司") && lines.contains("查看扣款顺序") && lines.contains("计入收支") &&
                lines.any { it.startsWith("账单分类 ") && it.length>5 }
        }
        return evidence.fact(ReceiptEvidence.Field.PAYMENT_TIME).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            evidence.time?.source=="PAYMENT" && lines.any {it.startsWith("-") && signedPrice.matches(it)} &&
            lines.any {it.startsWith("商品说明")} && lines.any {it.startsWith("收款方全称")}
    }

    private fun acceptedForWindow(pkg:String,activity:String,nodeText:String,ocrText:String,opaqueNativeRoot:Boolean,checks:FrameChecks):String? {
        if(pkg==UnionPayReceipt.PACKAGE) {
            if(activity!=UnionPayReceipt.ACTIVITY && !UnionPayReceipt.candidate(nodeText))return null
            val accepted=checks.acceptedText(ocrText) ?: return null
            val image=UnionPayReceipt.read(accepted) ?: return null
            val native=UnionPayReceipt.read(nodeText)
            if(native!=null && !native.sameDebit(image))return null
            return accepted
        }
        if(excluded.any {activity.contains(it)})return null
        if(PaymentPageIdentity.isStatementNavigation(pkg,activity,nodeText))return null
        val receipt = checks.acceptedText(ocrText) ?: return null
        val evidence=checks.evidence(receipt)
        // Alipay can withhold the order number until "more" is expanded.
        // Require its full detail layout, not just a success heading on a WebView.
        val layoutProof=pkg==AlipayPaymentResult.PACKAGE && opaqueNativeRoot && nodeText.isBlank() &&
            opaqueAlipayWebView(pkg,activity,nodeText) && evidence.detail && !evidence.completion &&
            evidence.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            evidence.fact(ReceiptEvidence.Field.ACCOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            evidence.time?.precision=="SECOND" && evidence.time?.source in setOf("PAYMENT","CREATION") &&
            completeAlipayLayout(receipt,evidence)
        val reviewable=evidence.canPrompt && (evidence.strictDetailProof || layoutProof ||
            (AlipayRefundReceipt.REVIEW in receipt && AlipayRefundReceipt.canonical(pkg,ocrText)==receipt))
        val completion by lazy(LazyThreadSafetyMode.NONE) { WalletPaymentCompletion.read(pkg,receipt) }
        val foreign by lazy(LazyThreadSafetyMode.NONE) {
            opaqueNativeRoot && ForeignReceipt.read(receipt)?.candidates?.contains("CNY")==false
        }
        val recovery=activity in setOf(OPAQUE_NATIVE_RECOVERY,OPAQUE_ALIPAY_RECOVERY)
        val web=opaqueWechatWebView(pkg,activity,nodeText) || opaqueAlipayWebView(pkg,activity,nodeText)
        if(recovery) {
            val expected=if(activity==OPAQUE_NATIVE_RECOVERY)WechatPaymentResult.PACKAGE else AlipayPaymentResult.PACKAGE
            if(pkg!=expected || nodeText.isNotBlank() || (!reviewable && completion==null && !foreign &&
                    !(opaqueNativeRoot && activity==OPAQUE_NATIVE_RECOVERY && opaqueMerchantReceipt(pkg,receipt,checks))))return null
        }
        // A shared web container alone cannot legitimize a quoted success image.
        // Short results also need the service's verified empty native-root profile.
        if(web && !reviewable && !(opaqueNativeRoot && completion!=null) && !foreign)return null
        // This known merchant container can expose no native nodes. A complete
        // dated, signed profile receipt with the same named merchant is independent
        // evidence; ordinary mini-program pages and short success captions are not.
        if(opaqueMerchantWindow(pkg,activity,nodeText) && !reviewable && !merchantProfileReceipt(pkg,receipt,checks) && !foreign)return null
        if(ReceiptEvidence.conflict(checks.evidence(nodeText),evidence)!=null)return null
        if(pkg==AlipayPaymentResult.PACKAGE && nodeText.isNotBlank() && !opaqueNativeRoot) {
            AlipayNativeRows.verifiedCodeReceipt(nodeText,receipt,checks)?.let {return it}
        }
        return receipt
    }

    // A damaged exit control may trigger a second read, never count as proof.
    // Keep this narrower than the normal gate: a known result header, one
    // standalone amount, and a short tail with visible return/finish text.
    private fun damagedExitAmount(lines: List<String>): String? {
        if (lines.size !in 4..12 || lines.sumOf { it.length } > 180) return null
        val tail = lines.last()
        if (tail.length !in 3..8 || !(tail.endsWith("返回") || tail.startsWith("完成")) ||
            tail == "完成并返回" || tail.any { it !in '一'..'鿿' }) return null
        if (lines.first() !in setOf("微信支付", "付款结果", "支付结果", "回首页", "支付成功", "付款成功", "转账成功") ||
            lines.take(3).count { it in setOf("支付成功", "付款成功", "转账成功") } != 1) return null
        val amount = Regex("""^[¥￥]?\s*([0-9]{1,8}\.[0-9]{2})$""")
        return lines.mapNotNull { amount.matchEntire(it)?.groupValues?.get(1) }.singleOrNull()
    }

    fun exitForRefinement(rows: String): String? {
        val lines = ScreenFields.collapse(rows.lines())
        if (damagedExitAmount(lines) == null || !needsSharperRead(rows)) return null
        return lines.last()
    }

    /** One sharper local pass only for a plausible receipt whose first read is incomplete.
     * Ordinary pages and explicitly rejected peer states must not double the OCR cost. */
    // Some dense WeChat identifiers lose the last digit when scaled down.
    // This is a retry hint, never a rule for inventing a digit or merging two IDs.
    fun shortWechatNumber(key:String?) = key!=null && key.startsWith("WECHAT_TXN:4") &&
        key.length=="WECHAT_TXN:".length+27 && key.substringAfter(':').all { it in '0'..'9' }

    /** Only for a same-visit retry or a human duplicate warning, never durable identity. */
    fun wechatDateRetry(a:String?,b:String?):Boolean {
        if(a?.startsWith("WECHAT_TXN:")!=true || b?.startsWith("WECHAT_TXN:")!=true)return false
        val (long,short)=if(a.length>b.length)a to b else b to a
        return kapi.core.llm.ReceiptFieldConsensus.repeatedWechatDateDigit(long.substringAfter(':'),short.substringAfter(':'))
    }

    fun isWechatPrefixPair(a:String?,b:String?):Boolean {
        if(a==null || b==null)return false
        val (short,long)=if(a.length<b.length)a to b else b to a
        return shortWechatNumber(short) && long.length==short.length+1 && long.startsWith(short) && long.last() in '0'..'9'
    }

    /** Alipay often hides its ID under 更多. Only compare alternate scales of this exact bitmap.
     * Neither the status nor the date may be inferred from a merchant match. */
    private val debitRow=Regex("""^-[¥￥]?\s*[0-9]+[.][0-9]{2}$""")
    private data class DetailRead(val name:String,val product:String,val price:String,val time:String,val account:String)
    private fun detailRead(raw:String):DetailRead? {
        if(raw.length>8000)return null
        val rows=ScreenshotBillParser.normalize(raw).lines()
        if(rows.firstOrNull()!="账单详情" || rows.size<7 || !debitRow.matches(rows[2]) ||
            rows.count {debitRow.matches(it)}!=1 || rows.none {it.startsWith("商品说明 ")} ||
            rows.any {it.contains("退款") || it.contains("对方账户") || it.startsWith("转账备注")})return null
        fun field(label:String)=rows.singleOrNull {it.startsWith(label+" ")}?.substringAfter(" ")?.trim()
        val time=field("支付时间")?.takeIf {it.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}"""))} ?: return null
        val method=SubWallet.normalizeOcrPaymentMethod(field("付款方式"))?.trimEnd('>',' ','›') ?: return null
        // Compare only the same bank, card kind and tail. Never rewrite the account in storage.
        val account=if(method.matches(Regex("""[一-鿿]{2,16}银行储蓋卡[(][0-9]{4}[)]""")))
            method.replace("储蓋卡","储蓄卡") else method
        val name=rows[1].trimStart('|','丨',' ')
        if(!MerchantConsensus.specific(name))return null
        return DetailRead(name,field("商品说明") ?: return null,rows[2],time,account)
    }
    fun alternateEdge(first:String,checks:FrameChecks):Int? {
        if(checks.pkg!=AlipayPaymentResult.PACKAGE || "商品说明" !in first)return null
        val frame=detailRead(first) ?: return null
        if(checks.acceptedText(first)==null)return if(frame.product==frame.name)2900 else 1920
        return if(frame.product!=frame.name && MerchantConsensus.supports(frame.name,frame.product))3200 else null
    }
    fun shopRead(first:String,alternate:String,checks:FrameChecks):String? {
        if(checks.pkg!=AlipayPaymentResult.PACKAGE)return null
        val a=detailRead(first) ?: return null
        val b=detailRead(alternate) ?: return null
        if(a.price!=b.price || a.time!=b.time || a.account!=b.account ||
            PaymentId.importIdentity(first)!=PaymentId.importIdentity(alternate) ||
            ReceiptCurrency.unsupportedSettlement(first) || ReceiptCurrency.unsupportedSettlement(alternate) ||
            PaymentGate.authenticationPending(first) || nonPayment.any(first::contains) ||
            PaymentGate.hardBoundaryProblem(first)!=null || ReceiptSettlement.problem(first)!=null ||
            WalletReceiptRecognition.status(checks.pkg,first.lines()).blocked ||
            WalletReceiptRecognition.hasMerchantConflict(first))return null
        val chosen=alternate.lines().toMutableList()
        if(chosen.size<3 || chosen[1].trimStart('|','丨',' ')!=b.name)return null
        chosen[1]=b.name
        val full=chosen.joinToString("\n")
        val e=checks.evidence(checks.acceptedText(full) ?: return null)
        if(e.verdict!=ReceiptEvidence.Verdict.READY || !e.detail || e.parsed?.merchant!=b.name ||
            e.time?.precision!="SECOND" || e.time?.source!="PAYMENT" || e.merchantProof==null)return null
        if(a.name==b.name && (MerchantConsensus.supports(a.name,a.product) ||
            MerchantConsensus.supports(b.name,b.product)))return full
        // Prefer native pixels over a downsample only when the same one-character
        // change occurs in *both* independent regions and the rest is identical.
        if(kapi.core.llm.OcrNameConsensus.similarName(a.name,b.name) && a.product.startsWith(a.name) &&
            b.product.startsWith(b.name) && a.product.removePrefix(a.name)==b.product.removePrefix(b.name) &&
            MerchantConsensus.supports(b.name,b.product) && checks.acceptedText(first)!=null)return full
        return null
    }

    fun needsSharperRead(text:String,checks:FrameChecks?=null):Boolean {
        fun recognized(pkg:String,raw:String):Boolean =
            if(checks!=null && checks.pkg==pkg)checks.acceptedText(raw)!=null else accepted(pkg,raw)!=null
        val clean=ScreenshotBillParser.normalize(text)
        if(UnionPayReceipt.candidate(clean))return UnionPayReceipt.read(clean)==null
        if(nonPayment.any(clean::contains) || PeerPaymentReceipt.rejectionReason(clean)!=null || !PaymentGate.hasAmount(clean))return false
        val lines=ScreenFields.collapse(clean.lines())
        // Short cashier results have no date/id/detail title. A damaged field
        // label may need the original pixels too; this grants a read, not a
        // payment. The complete result and financial-conflict gates still apply.
        val shortResult=lines.size in 4..20 && lines.sumOf {it.length}<=240 &&
            lines.firstOrNull() in setOf("回首页","返回商家","微信支付","付款结果","支付结果","支付成功","付款成功","支付完成","转账成功","交易成功") &&
            lines.take(4).any {it in setOf("支付成功","付款成功","支付完成","转账成功","交易成功")} &&
            lines.lastOrNull() in setOf("完成","返回商家","返回小程序","完成并返回","返回应用")
        if(shortResult || damagedExitAmount(lines)!=null)return packages.none {recognized(it,clean)}
        val detail=lines.take(8).any {it in titles} || merchantTransactionTab(lines) || PaymentId.authoritative(clean)!=null
        if(!detail || fields.count(clean::contains)<2)return false
        // A usable amount is insufficient in an opaque WebView: OCR can read a
        // status glyph incorrectly while every numeric field is already usable.
        // Re-read the actual pixels; never replace an unknown status with success.
        val status=ScreenFields.valueNear(lines,"当前状态",ScreenFields.orientation(lines))
            ?: ScreenFields.valueNear(lines,"交易状态",ScreenFields.orientation(lines))
        val settled=status?.let(PaymentGate::isSettledStatusLine)==true || lines.any(PaymentGate::isSettledStatusLine) ||
            PeerPaymentReceipt.read(clean)!=null || WalletRefundReceipt.read(clean)!=null || ForeignReceipt.review(clean)!=null
        if(!settled && !AlipayEscrow.paid(checks?.pkg,lines))return true
        if(checks?.evidence(clean)?.merchantProof?.retry==true)return true
        if(checks?.pkg==WechatPaymentResult.PACKAGE && shortWechatNumber(PaymentId.importIdentity(clean)))return true
        return packages.none {pkg->recognized(pkg,clean)} ||
            ScreenshotBillParser.needsRefinement(LocalTextParser.parse(clean,0),clean)
    }

    // A second scale of the SAME bitmap can resolve glyphs in a damaged status.
    // Never repair a string or copy a field across reads. Require a complete,
    // independent receipt with identical transaction, amount, time and direction.
    fun retryStatus(checks:FrameChecks,first:String):Boolean {
        if(checks.pkg!=WechatPaymentResult.PACKAGE || "当前状态" !in first ||
            "加载中" in first || PaymentGate.authenticationPending(first))return false
        val a=checks.evidence(first)
        return a.reason==ReceiptEvidence.Reason.STATUS_UNVERIFIED && a.identity!=null &&
            a.detail && a.fact(ReceiptEvidence.Field.PAYMENT_TIME).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            a.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED
    }

    fun verifiedStatusRead(checks:FrameChecks,first:String,alternate:String):Boolean {
        if(!retryStatus(checks,first))return false
        val a=checks.evidence(first)
        val b=checks.evidence(alternate)
        return b.verdict==ReceiptEvidence.Verdict.READY && b.detail && a.identity==b.identity &&
            a.parsed?.direction==b.parsed?.direction &&
            listOf(ReceiptEvidence.Field.PAID_AMOUNT,ReceiptEvidence.Field.CURRENCY,ReceiptEvidence.Field.PAYMENT_TIME)
                .all { a.fact(it).confidence==ReceiptEvidence.Confidence.VERIFIED && a.fact(it)==b.fact(it) } &&
            checks.acceptedText(alternate)!=null
    }

    /** Never replace an existing readable amount/direction or conflicting payment identity. */
    fun clearerRead(first:String,sharper:String,checks:FrameChecks?=null):String {
        val a=ScreenshotBillParser.normalize(first);val b=ScreenshotBillParser.normalize(sharper)
        if(packages.none {pkg->accepted(pkg,b)!=null})return first
        if(ReceiptCurrency.unsupportedSettlement(a)!=ReceiptCurrency.unsupportedSettlement(b))return first
        fun signedHeader(value:String)=value.lines().map(String::trim)
            .filter {Regex("^[+-]\\s*(?:[¥￥]\\s*)?\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?\\s*元?$").matches(it)}
            .singleOrNull()?.first()
        val beforeSign=signedHeader(a);val afterSign=signedHeader(b)
        if(beforeSign!=null && afterSign!=null && beforeSign!=afterSign)return first
        val low=LocalTextParser.parse(a,0);val high=LocalTextParser.parse(b,0) ?: return first
        if(packages.any {reviewableDetail(it,a)} && packages.none {reviewableDetail(it,b)})return first
        // A complete cashier result legitimately has no payment date/order id.
        // Its exact template may qualify the sharper read without manufacturing
        // those fields; all value/direction/id conflicts below are still refused.
        val completed=WalletPaymentCompletion.packages.any {WalletPaymentCompletion.read(it,b,allowOcrRepair=true)!=null}
        damagedExitAmount(ScreenFields.collapse(a.lines()))?.let { amount ->
            if (!completed || kapi.core.llm.Money.parse(amount)?.minor != high.best?.amountMinor) return first
        }
        if(low?.best!=null && (low.best!!.amountMinor!=high.best?.amountMinor || low.direction!=high.direction))return first
        val before=PaymentId.importIdentity(a)
        val after=PaymentId.importIdentity(b)
        if(checks!=null && checks.evidence(a).merchantProof?.grade==MerchantConsensus.Grade.CONFLICT)return first
        if(before!=null && after!=null && before!=after) {
            if(!shortWechatNumber(before) || !isWechatPrefixPair(before,after))return first
            val old=ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,a)
            val next=ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,b)
            // Choose the complete higher resolution frame as a whole, only when
            // independent fields agree. Never splice values across frames.
            return if(old.canPrompt && next.verdict==ReceiptEvidence.Verdict.READY && next.strictDetailProof &&
                old.time?.source=="PAYMENT" && old.time.precision=="SECOND" &&
                next.time?.selectedAt==old.time.selectedAt && next.time?.source=="PAYMENT" &&
                listOf(ReceiptEvidence.Field.PAID_AMOUNT,ReceiptEvidence.Field.MERCHANT,ReceiptEvidence.Field.ACCOUNT).all {
                    old.fact(it).value!=null && old.fact(it)==next.fact(it)
                }) sharper else first
        }
        if(checks!=null) {
            val old=checks.evidence(a)
            if(old.canPrompt && old.merchantProof?.retry==true)
                return if(MerchantConsensus.preferSecond(old,checks.evidence(b)))sharper else first
        }
        if(!completed && ScreenshotBillParser.needsRefinement(high,b))return first
        return if(ScreenshotBillParser.quality(high,b)>=ScreenshotBillParser.quality(low,a)) sharper else first
    }

    /** Alipay places reward, insurance and loan amounts below its five-field header.
     * Only a top native header plus the real bottom completion control can isolate it. */
    private fun alipayOcrReceipt(lines: List<String>): String? {
        if (lines.firstOrNull() !in setOf("回首页", "返回商家") || lines.lastOrNull() != "完成") return null
        val status = Regex("^[O〇◯○0]?\\s*(支付成功|付款成功|转账成功|交易成功)$")
        if (lines.take(3).none { status.matches(it) }) return null
        val method = lines.take(9).indexOfFirst { it.startsWith("付款方式") || it.startsWith("支付方式") }
        if (method < 0) return null
        val separate = lines[method].trim() in setOf("付款方式", "支付方式")
        val end = method + if (separate) 2 else 1
        if (end > lines.size) return null
        val header = lines.take(end).map { status.matchEntire(it)?.groupValues?.get(1) ?: it }
        return AlipayPaymentResult.canonicalText((header + "完成").joinToString("\n"))
    }
}

/** Three normal attempts, with at most two further loading-only recovery frames.
 * Cross-window and cross-wallet starts remain 500 ms apart. Only an
 * unfinished merchant profile or verified loading mask may advance a same-visit probe.
 * A minute-wide quota made ordinary foreground navigation queue for tens of seconds.
 * The active-page checks and cancellation in WalletOcrFallback bound work to the visible
 * visit; the interval protects the screenshot API without starving the next receipt.
 * No text or pixels are retained here.
 */
class WalletOcrBudget {
    private val attempts = linkedMapOf<String, Int>()
    private val emptyFrames = linkedMapOf<String, Int>()
    // Preserve the global screenshot interval and an absolute per-page bound,
    // while charging only substantive frames to the recognition budget.
    fun deferEmpty(key:String,rapid:Boolean=false):Boolean {
        val n=attempts[key] ?: return false
        val waits=emptyFrames[key] ?: 0
        if(n!=1 || waits>=(if(rapid) 22 else 11))return false
        attempts[key]=0
        emptyFrames[key]=waits+1
        while(emptyFrames.size>24)emptyFrames.remove(emptyFrames.keys.first())
        return true
    }
    // A heads-up notification may also arrive after a failed OCR pass. Return only
    // the current capture slot. Preserve earlier attempts and the last capture time.
    fun deferObscured(key:String):Boolean {
        val n=attempts[key] ?: return false
        val waits=emptyFrames[key] ?: 0
        if(lastKey!=key || n !in 1..4 || waits>=11)return false
        attempts[key]=n-1
        emptyFrames[key]=waits+1
        while(emptyFrames.size>24)emptyFrames.remove(emptyFrames.keys.first())
        return true
    }
    companion object { const val PROFILE_INTERVAL_MS=385L; const val BODY_INTERVAL_MS=350L }
    private var last = Long.MIN_VALUE
    private var lastKey:String?=null
    /** Null means this page is finished. A new visit waits at most 500 ms. */
    fun retryAfter(key:String, now:Long, loadingRecovery:Boolean=false, profileRetry:Boolean=false, bodyRetry:Boolean=false):Long? {
        if ((attempts[key] ?: 0) >= if(loadingRecovery)5 else 3) return null
        val interval=when {
            lastKey!=key -> 500L
            bodyRetry -> BODY_INTERVAL_MS
            profileRetry -> PROFILE_INTERVAL_MS
            else -> 500L
        }
        return if(last==Long.MIN_VALUE) 0 else (interval-(now-last)).coerceIn(0,interval)
    }
    fun acquire(key: String, now: Long, loadingRecovery:Boolean=false, profileRetry:Boolean=false, bodyRetry:Boolean=false): Boolean {
        if (retryAfter(key,now,loadingRecovery,profileRetry,bodyRetry) != 0L) return false
        lastKey=key
        attempts[key] = (attempts[key] ?: 0) + 1
        while (attempts.size > 24) attempts.remove(attempts.keys.first())
        last = now
        return true
    }
    fun stop(key: String) { attempts[key] = 5 }
}
