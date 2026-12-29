package kapi.core.auto

import kapi.core.auto.ReceiptEvidence.Confidence
import kapi.core.auto.ReceiptEvidence.Field
import kapi.core.llm.ScreenshotBillParser

/** Ordinal evidence grades, not statistical probabilities. Never opens the payment gate. */
object MerchantConsensus {
    const val OCR_REVIEW="商户文字识别有分歧待核对"
    // An internal final line in wallet OCR, not a merchant, field or payment identifier.
    fun withoutReview(text:String)=text.removeSuffix("\n"+OCR_REVIEW)
    fun carryReview(text:String,disputed:Boolean):String =
        if(disputed && text.isNotBlank() && !text.endsWith("\n"+OCR_REVIEW)) text+"\n"+OCR_REVIEW else text
    enum class Grade { CONFLICT, MISSING, WEAK, SINGLE, CORROBORATED }
    data class Proof(val grade:Grade,val basis:String,val retry:Boolean=false)
    private fun platform(value:String)=MerchantName.platform(value)!=null || value in setOf("微信支付","支付宝","财付通")
    private val separator=Regex("[\\s　]+")
    fun key(value:String)=value.replace('（','(').replace('）',')').replace(separator,"").lowercase()
    fun specific(value:String)=!platform(key(value)) && value.length in 3..50 &&
        value.any(Char::isLetter) && !MerchantName.isInterfaceLabel(value) &&
        !MerchantName.isMetadataRow(value) && !MerchantName.isFundingValue(value) && !damaged(value)
    private fun damaged(s:String)=s.any { it in "�…?？" } || "..." in s ||
        s.trim() in setOf("图片","广告","查看更多","订单服务","交易记录","账单记录","商户服务","查看商户","小程序")
    private val storeLabels=listOf("门店名称","店铺名称","消费门店")
    // Never read a note or product in the opposite column as an explicit store.
    private fun storefronts(lines:List<String>):List<String> {
        if(lines.none {row->storeLabels.any(row::startsWith)})return emptyList()
        val order=ScreenFields.orientation(lines)
        return lines.indices.flatMap {i->
            val row=lines[i]
            val k=storeLabels.firstOrNull {row==it || row.startsWith(it) && row.getOrNull(it.length) in listOf(' ',':','：')}
                ?: return@flatMap emptyList()
            if(row!=k)return@flatMap listOf(row.drop(k.length).trimStart(' ',':','：'))
            val options=when(order) {
                ScreenFields.Orientation.VALUE_BEFORE_LABEL -> listOf(i-1)
                ScreenFields.Orientation.VALUE_AFTER_LABEL -> listOf(i+1)
                null -> listOf(i-1,i+1)
            }
            options.filterNot {MerchantName.belongsToMetadata(lines,it,order)}.mapNotNull(lines::getOrNull)
        }.filter {specific(it) && ScreenFields.isUsableValue(it) && !PaymentGate.hasAmount(it) &&
            !PaymentGate.hasStrongVerb(it) && !it.contains("http",ignoreCase=true)}
            .distinctBy(::key)
    }

    fun storeConflict(raw:String):Boolean {
        if(raw.length>8000 || !listOf("门店名称","消费门店","店铺名称").any(raw::contains))return false
        val lines=ScreenFields.collapse(raw.lines())
        val stores=storefronts(lines).map(::key).toSet()
        val title=lines.mapNotNull(MerchantName::platform).distinct().singleOrNull()
        val branch=MerchantName.branchFromProduct(lines,title)
        return stores.size>1 || (branch!=null && stores.any {it!=key(branch)})
    }
    // Product can corroborate a visible storefront, never provide a free-form payee by itself.
    internal fun supports(heading:String,product:String):Boolean {
        if(!specific(heading))return false
        val h=key(heading)
        val p=key(product)
        val brand=h.substringBefore('(')
        return p==h || p==h+"订单" || (brand.length>=4 && h.endsWith("店)") && p==brand+"订单") ||
            (h.length>=4 && p.startsWith(h) && p.drop(h.length).matches(Regex("[一-鿿]{1,12}店")))
    }
    // Prefer an independently visible brand over a damaged corporate suffix.
    // No name is synthesized. All characters of the brand must be present in
    // the title, a numbered outlet / brand order and the legal payee field.
    private val damagedSuffixes=setOf("服份有限公司","股分有限公司","股份有限公可","股份有限公同","有限公可","有限公同")
    private val companyEndings=damagedSuffixes+setOf("股份有限公司","有限公司","有限责任公司")
    private val outletCode=Regex("[0-9]{3,9}(?:门?店)?")
    private val brandTitle=Regex("[一-鿿A-Za-z·][一-鿿A-Za-z0-9·]{2,21}")
    private val competingPayee=listOf("收款商户","商户名称","商家名称","收款人","消费门店","店铺名称","门店名称")
    private val productCells=listOf("商品说明","商品名称","商品")
    private val companyCells=listOf("商户全称","收款方全称")
    // Restrict joined OCR cells to the specific product and legal-name labels;
    // never strip arbitrary prefixes from a payee or transaction number.
    private fun brandCells(lines:List<String>,labels:List<String>):List<String> {
        val order=ScreenFields.orientation(lines)
        return lines.indices.mapNotNull { i->
            val row=lines[i]
            val label=labels.firstOrNull(row::startsWith) ?: return@mapNotNull null
            val raw=if(row==label) lines.getOrNull(if(order==ScreenFields.Orientation.VALUE_BEFORE_LABEL)i-1 else i+1)
                else row.drop(label.length).trimStart(' ',':','：')
            raw.orEmpty().filterNot(Char::isWhitespace)
        }
    }
    private fun brandReceipt(lines:List<String>,heading:String):String? {
        if(!brandTitle.matches(heading) || !specific(heading) || heading.endsWith("公司") ||
            lines.any {row-> competingPayee.any(row::startsWith)})return null
        val item=brandCells(lines,productCells).singleOrNull() ?: return null
        if(!item.startsWith(heading))return null
        val tail=item.drop(heading.length)
        if(tail !in setOf("","订单") && !outletCode.matches(tail))return null
        val company=brandCells(lines,companyCells).filterNot { it==heading }.singleOrNull() ?: return null
        return company.takeIf { it.startsWith(heading) && it.drop(heading.length) in companyEndings }
    }

    private const val BRAND_PROOF="标题、商品与收款主体名称一致"
    /** Only propose a correction for an already matched OCR row. Never use
     * the company suffix as a payment key or teach it to the category model. */
    @JvmOverloads fun damagedCompanyUpdate(previous:String?,e:ReceiptEvidence.Assessment,note:String?=null):Boolean {
        val proof=e.merchantProof ?: return false
        if(previous==null ||
            e.verdict!=ReceiptEvidence.Verdict.READY || !e.detail || e.completion ||
            e.fact(Field.MERCHANT).confidence!=Confidence.VERIFIED || e.reviewFields.isNotEmpty())return false
        val heading=e.fact(Field.MERCHANT).value ?: return false
        if(!previous.startsWith(heading) || previous.drop(heading.length) !in damagedSuffixes)return false
        if(proof.basis!=BRAND_PROOF || proof.grade!=Grade.CORROBORATED) {
            // The legal-name label may be missing. Only an exact stored transaction
            // may offer a review from the title, outlet code and merchant mini-app.
            // Do not raise the evidence grade or change the stored merchant.
            if(proof.grade!=Grade.SINGLE || proof.retry || !e.strictDetailProof ||
                e.packageName!=WechatPaymentResult.PACKAGE || e.identity?.provider?.startsWith("WECHAT_TXN:")!=true ||
                !brandTitle.matches(heading) || !specific(heading))return false
            val rows=e.text.lines().map { it.trim() }
            if(rows.any {row->row==OCR_REVIEW || competingPayee.any(row::startsWith)})return false
            val amount=e.parsed?.best?.amountMinor ?: return false
            if(ScreenshotBillParser.displayHeading(e.text,amount)!=heading)return false
            val outlet=brandCells(rows,productCells).singleOrNull() ?: return false
            if(!outlet.startsWith(heading) || !outletCode.matches(outlet.drop(heading.length)))return false
            val mini=brandCells(rows,listOf("商家小程序")).singleOrNull()?.trimEnd('>','›','〉')
            if(mini!=heading)return false
            val legal=brandCells(rows,companyCells).filterNot {it==heading}
            if(legal.size>1 || legal.any { !it.startsWith(heading) || it.drop(heading.length) !in companyEndings })return false
        }
        if(e.identity!=null)return e.strictDetailProof &&
            (e.packageName==WechatPaymentResult.PACKAGE && e.identity.provider.startsWith("WECHAT_TXN:") ||
             e.packageName==AlipayPaymentResult.PACKAGE && e.identity.provider.startsWith("ALIPAY_TXN:"))
        if(note==null || e.packageName!=WechatPaymentResult.PACKAGE ||
            e.fact(Field.ACCOUNT).confidence!=Confidence.VERIFIED ||
            listOf("单号","交易号","订单号").any {it in e.text || it in note})return false
        val product=brandCells(e.text.lines(),productCells).singleOrNull() ?: return false
        return product==note.trim() && product.startsWith(heading) && product.endsWith("店") &&
            outletCode.matches(product.drop(heading.length))
    }

    // Never substitute a brand from the title alone. This is only a review suggestion
    // for conflicting OCR, not a verified payee, classification or payment identity.
    private data class Service(val title:String,val product:String,val payee:String)
    private val services=listOf(
        Service("哔哩哔哩弹幕网","bilibili","上海宽娱数码科技有限公司"),
        Service("腾讯视频","腾讯视频","深圳市腾讯计算机系统有限公司"),
        Service("腾讯文档","腾讯文档","深圳市腾讯计算机系统有限公司"),
        Service("爱奇艺","iqiyi","北京爱奇艺科技有限公司")
    )
    internal fun reviewSuggestion(lines:List<String>,name:String):String? {
        val title=key(name)
        if(services.any {it.title==title} || title.any {it !in '一'..'鿿'} || lines.any {line->
                listOf("门店名称","店铺名称","消费门店").any(line::startsWith)
            })return null
        val order=ScreenFields.orientation(lines)
        fun field(vararg labels:String)=labels.flatMap {ScreenFields.valuesNear(lines,it,order)}
            .map(::key).distinct().singleOrNull()
        val item=field("商品说明","商品","商品名称") ?: return null
        val company=field("收款方全称") ?: return null
        if(company.any {it !in '一'..'鿿'})return null
        val latin=item.takeWhile {it in 'a'..'z' || it.isDigit()}
        return services.singleOrNull {s->
            title.length==s.title.length && title.indices.count {title[it]!=s.title[it]} <= (title.length-1)/2 &&
                (if(latin.isEmpty())item.startsWith(s.product) else latin==s.product ||
                    (latin.length==s.product.length && latin.length>=7 && latin.indices.count {latin[it]!=s.product[it]}==1)) &&
                kotlin.math.abs(company.length-s.payee.length)<=1 &&
                kapi.core.llm.OcrNameConsensus.distance(company,s.payee)<=1
        }?.title
    }

    internal fun assess(lines:List<String>,text:String,amount:Long,primary:WalletMerchantEvidence.Choice,
                        allowBranch:Boolean):Pair<WalletMerchantEvidence.Choice,Proof> {
        fun withheld(conflict:Boolean,why:String)=WalletMerchantEvidence.Choice(null,
            if(conflict) Confidence.CONFLICT else Confidence.UNVERIFIED,why) to
            Proof(if(conflict) Grade.CONFLICT else Grade.WEAK,why,true)
        if(primary.confidence==Confidence.CONFLICT)return withheld(true,"商户字段不一致")
        val name=if(primary.label=="微信二维码收款方")primary.name else primary.name?.let(MerchantName::storefrontText)
        if(name!=null && name!=primary.name && (!ScreenFields.isUsableValue(name) ||
                MerchantName.isInterfaceLabel(name) || MerchantName.isMetadataRow(name) ||
                MerchantName.isFundingValue(name) || PaymentGate.hasStrongVerb(name) ||
                PaymentGate.hasAmount(name) || platform(name)))
            return withheld(false,"商户名称可能是界面文字")
        val clean=if(name==primary.name)primary else primary.copy(name=name)
        val order=ScreenFields.orientation(lines)
        fun values(vararg labels:String)=labels.flatMap { ScreenFields.valuesNear(lines,it,order) }.distinctBy(::key)
        val products=values("商品","商品说明","商品名称")
        val stores=storefronts(lines)
        val branch=if(allowBranch) MerchantName.branchFromProduct(lines,name) else null
        if(stores.size>1 || branch!=null && stores.any { key(it)!=key(branch) } ||
            stores.isNotEmpty() && storeConflict(text))
            return withheld(true,"门店信息不一致")
        val store=stores.singleOrNull()
        val heading=ScreenshotBillParser.displayHeading(text,amount)?.let(MerchantName::storefrontText)
        val item=products.singleOrNull()
        if(store==null && branch==null && heading!=null && products.size<=1 &&
            (item!=null || lines.any {it.startsWith("商品"+heading)}) &&
            name!=null && primary.confidence==Confidence.VERIFIED && lines.none {it==OCR_REVIEW} &&
            (name==heading || name.endsWith("公司") || damagedSuffixes.any(name::endsWith))) {
            val company=brandReceipt(lines,heading)
            if(company!=null && (name==heading || allowBranch && name==company))
                return WalletMerchantEvidence.Choice(heading,Confidence.VERIFIED,"账单标题与商品") to
                    Proof(Grade.CORROBORATED,BRAND_PROOF)
        }
        val repeated=store!=null && item!=null && (key(item)==key(store) ||
            key(item).startsWith(key(store)+"-") || key(item).startsWith(key(store)+"·"))
        if(heading!=null && item!=null && name!=null && name!=heading && supports(heading,item) &&
            (store==null || key(store)==key(heading)) &&
            lines.any {it.startsWith("收款方全称")} && lines.none {it.startsWith("商户名称") || it.startsWith("商家名称") || it.startsWith("商户全称")} &&
            (name.endsWith("公司") || name.contains("个体工商户") || name.endsWith("经营部"))) {
            return WalletMerchantEvidence.Choice(heading,Confidence.VERIFIED,"账单标题与商品") to
                Proof(Grade.CORROBORATED,"标题、商品一致，保留收款主体供核对")
        }
        if(store!=null && allowBranch && name!=null && platform(name) && (repeated || branch!=null))
            return WalletMerchantEvidence.Choice(store,Confidence.VERIFIED,"门店与商品") to
                Proof(Grade.CORROBORATED,"门店名称与商品一致")
        if(branch!=null && !branch.endsWith(")") && !branch.endsWith("）"))
            return WalletMerchantEvidence.Choice(branch,Confidence.UNVERIFIED,"商品中的候选商户") to
                Proof(Grade.SINGLE,"仅有平台商品名称，请核对门店",true)
        if(branch!=null)return WalletMerchantEvidence.Choice(branch,Confidence.VERIFIED,"商品中的平台门店") to
            Proof(if(name!=null || store!=null) Grade.CORROBORATED else Grade.SINGLE,
                if(name!=null) "平台与商品门店一致" else "商品含门店和平台标识",name==null)
        if(name==null)return primary to Proof(Grade.MISSING,"缺少可靠的商户字段",true)
        if(damaged(name))return withheld(false,"名称可能截断或含页面控件")
        if(store!=null && allowBranch && MerchantName.platform(name)!=null && products.size<=1)
            return WalletMerchantEvidence.Choice(store,Confidence.UNVERIFIED,"平台门店字段") to
                Proof(Grade.SINGLE,"平台仅提供门店名称，请核对",true)
        val explicit=values("商户全称","商户名称","商家名称","收款商户","收款方全称","收款方")
        val id=key(name)
        val sources=mutableListOf<String>()
        // A geometry-derived 商户全称 line is a copy of the heading, not a second vote.
        val copied=heading!=null && key(heading)==id && lines.take(2).any {
            it.startsWith("商户全称") && key(MerchantName.storefrontText(it.removePrefix("商户全称").trimStart(' ',':','：')))==id
        }
        if(!copied && explicit.any {key(MerchantName.storefrontText(it))==id})sources+="商户字段"
        if(heading!=null && key(heading)==id)sources+="标题"
        if(store!=null && key(store)==id)sources+="门店"
        if(item!=null && id.length>=3 && (supports(name,item) || key(item).startsWith(id+"-")))sources+="商品"
        if(platform(name))return primary to Proof(Grade.WEAK,"仅识别到平台，未核实门店",true)
        if(sources.size>=2)return clean to Proof(Grade.CORROBORATED,sources.joinToString("、")+"一致")
        return clean to Proof(Grade.SINGLE,sources.firstOrNull() ?: "账单商户",id.length<=1)
    }

    /** A one-character discrepancy can distinguish two different locations. */
    fun possibleStoreTypo(previous:String?,candidate:String):Boolean {
        if(!kapi.core.llm.OcrNameConsensus.similarName(previous,candidate))return false
        val old=key(previous ?: return false)
        val current=key(candidate)
        if(old.substringAfter('(',"")!=current.substringAfter('(',""))return false
        if(old.endsWith("店") || current.endsWith("店")) {
            val at=old.indices.firstOrNull {old[it]!=current.getOrNull(it)} ?: return false
            if(at>=minOf(old.length,current.length)-4 ||
                old[at] in "东西南北中上下前后" || current.getOrNull(at)?.let {it in "东西南北中上下前后"}==true)return false
        }
        return true
    }

    /** Review after a transaction has already matched. Never used to link records.
     * A collapsed Alipay page may lack an order number. The original stored product,
     * current visible heading and 商品说明 must then all be the exact same storefront.
     * Only flag shortened OCR with retained characters, never another branch. */
    fun corroboratedStoreUpdate(previous:String?,note:String?,e:ReceiptEvidence.Assessment):Boolean {
        if(e.packageName!=AlipayPaymentResult.PACKAGE || e.verdict!=ReceiptEvidence.Verdict.READY ||
            e.merchantProof?.grade!=Grade.CORROBORATED || e.merchantProof?.retry!=false || !e.detail || e.completion ||
            e.fact(Field.ACCOUNT).confidence!=Confidence.VERIFIED ||
            e.fact(Field.MERCHANT).confidence!=Confidence.VERIFIED)return false
        val shop=e.fact(Field.MERCHANT).value ?: return false
        val old=previous?.trim() ?: return false
        if(note?.trim()!=shop || !specific(shop) || old==shop ||
            !shop.endsWith("店") || shop.length !in 6..30 || old.length !in 4..(shop.length-2) ||
            listOf("店","分部","路","街","区","村","广场","中心","总号","公司").any(old::contains) ||
            old.drop(2).any {it in "东西南北"} || !shop.startsWith(old.take(2)) || old.any { it !in '一'..'鿿' } || shop.any { it !in '一'..'鿿' })return false
        val amount=e.parsed?.best?.amountMinor ?: return false
        val rows=e.text.lines()
        if(ScreenshotBillParser.displayHeading(e.text,amount)!=shop ||
            ScreenFields.valuesNear(rows,"商品说明",ScreenFields.orientation(rows)).singleOrNull()!=shop)return false
        // A damaged OCR abbreviation sometimes reorders blocks of two characters.
        // Require a second matching bigram outside the prefix. Allow a single
        // noisy glyph only on longer labels. Do not match different addresses.
        val stem=shop.drop(2).dropLast(1)
        val tail=old.drop(2)
        if(tail.windowed(2).none(stem::contains))return false
        val remaining=stem.toMutableList()
        return tail.count { !remaining.remove(it) } <= (if(old.length>=6)1 else 0)
    }

    // Same pixels, two resolutions. Select an entire reading, never concatenate two receipts.
    fun preferSecond(a:ReceiptEvidence.Assessment,b:ReceiptEvidence.Assessment):Boolean {
        if(OCR_REVIEW in a.text)return false
        val old=a.merchantProof ?: return false
        val next=b.merchantProof ?: return false
        if(!old.retry || old.grade==Grade.CONFLICT || next.grade<=old.grade || next.grade<Grade.SINGLE ||
            !a.canPrompt || !a.strictDetailProof || !b.strictDetailProof || b.verdict!=ReceiptEvidence.Verdict.READY ||
            a.identity==null || a.identity!=b.identity || ReceiptEvidence.conflict(a,b)!=null ||
            a.time?.source!="PAYMENT" || b.time?.source!="PAYMENT" || a.time.precision!="SECOND" ||
            b.time.precision!="SECOND" || a.time.selectedAt!=b.time.selectedAt)return false
        if(!listOf(Field.ACCOUNT,Field.PAID_AMOUNT,Field.CURRENCY).all {
            a.fact(it).value!=null && a.fact(it).value==b.fact(it).value &&
                a.fact(it).confidence==Confidence.VERIFIED && b.fact(it).confidence==Confidence.VERIFIED
        })return false
        val original=a.fact(Field.MERCHANT).value ?: return true
        return original==b.fact(Field.MERCHANT).value || platform(original) &&
            MerchantName.branchFromProduct(b.text.lines(),original)==b.fact(Field.MERCHANT).value
    }
}
