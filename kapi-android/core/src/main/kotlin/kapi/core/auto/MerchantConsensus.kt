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
    private val platforms=setOf("美团","饿了么","淘宝","天猫","京东","拼多多","抖音","微信支付","支付宝","财付通")
    private val separator=Regex("[\\s　]+")
    fun key(value:String)=value.replace('（','(').replace('）',')').replace(separator,"").lowercase()
    fun specific(value:String)=key(value) !in platforms && value.length in 3..50 &&
        value.any(Char::isLetter) && !MerchantName.isInterfaceLabel(value) &&
        !MerchantName.isMetadataRow(value) && !MerchantName.isFundingValue(value) && !damaged(value)
    private fun damaged(s:String)=s.any { it in "�…?？" } || "..." in s ||
        s.trim() in setOf("图片","广告","查看更多","订单服务","交易记录","账单记录","商户服务","查看商户","小程序")
    fun storeConflict(raw:String):Boolean {
        if(raw.length>8000 || !listOf("门店名称","消费门店","店铺名称").any(raw::contains))return false
        val lines=ScreenFields.collapse(raw.lines())
        val order=ScreenFields.orientation(lines)
        val stores=listOf("门店名称","店铺名称","消费门店").flatMap {
            ScreenFields.valuesNear(lines,it,order)
        }.filter(::specific).map(::key).toSet()
        val branch=MerchantName.branchFromProduct(lines,null)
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
        val name=primary.name
        val order=ScreenFields.orientation(lines)
        fun values(vararg labels:String)=labels.flatMap { ScreenFields.valuesNear(lines,it,order) }.distinctBy(::key)
        val products=values("商品","商品说明","商品名称")
        val stores=values("门店名称","店铺名称","消费门店").filter(::specific)
        val branch=if(allowBranch) MerchantName.branchFromProduct(lines,name) else null
        if(stores.isNotEmpty() && storeConflict(text))
            return withheld(true,"门店信息不一致")
        val store=stores.singleOrNull()
        val heading=ScreenshotBillParser.displayHeading(text,amount)
        val item=products.singleOrNull()
        val repeated=store!=null && item!=null && (key(item)==key(store) ||
            key(item).startsWith(key(store)+"-") || key(item).startsWith(key(store)+"·"))
        if(heading!=null && item!=null && name!=null && name!=heading && supports(heading,item) &&
            (store==null || key(store)==key(heading)) &&
            lines.any {it.startsWith("收款方全称")} && lines.none {it.startsWith("商户名称") || it.startsWith("商家名称") || it.startsWith("商户全称")} &&
            (name.endsWith("公司") || name.contains("个体工商户") || name.endsWith("经营部"))) {
            return WalletMerchantEvidence.Choice(heading,Confidence.VERIFIED,"账单标题与商品") to
                Proof(Grade.CORROBORATED,"标题、商品一致，保留收款主体供核对")
        }
        if(branch!=null && !branch.endsWith(")") && !branch.endsWith("）"))
            return WalletMerchantEvidence.Choice(branch,Confidence.UNVERIFIED,"商品中的候选商户") to
                Proof(Grade.SINGLE,"仅有平台商品名称，请核对门店",true)
        if(branch!=null)return WalletMerchantEvidence.Choice(branch,Confidence.VERIFIED,"商品中的平台门店") to
            Proof(if(name!=null || store!=null) Grade.CORROBORATED else Grade.SINGLE,
                if(name!=null) "平台与商品门店一致" else "商品含门店和平台标识",name==null)
        if(name==null)return primary to Proof(Grade.MISSING,"缺少可靠的商户字段",true)
        if(damaged(name))return withheld(false,"名称可能截断或含页面控件")
        if(repeated && store!=null && name in platforms && allowBranch && MerchantName.branchFromProduct(lines,null)==null)
            return WalletMerchantEvidence.Choice(store,Confidence.VERIFIED,"门店与商品") to
                Proof(Grade.CORROBORATED,"门店名称与商品一致")
        val explicit=values("商户全称","商户名称","商家名称","收款商户","收款方全称","收款方")
        val id=key(name)
        val sources=mutableListOf<String>()
        // A geometry-derived 商户全称 line is a copy of the heading, not a second vote.
        val copied=heading!=null && key(heading)==id && lines.take(2).any {
            it.startsWith("商户全称") && key(it.removePrefix("商户全称").trimStart(' ',':','：'))==id
        }
        if(!copied && explicit.any {key(it)==id})sources+="商户字段"
        if(heading!=null && key(heading)==id)sources+="标题"
        if(store!=null && key(store)==id)sources+="门店"
        if(item!=null && id.length>=3 && (supports(name,item) || key(item).startsWith(id+"-")))sources+="商品"
        if(name in platforms)return primary to Proof(Grade.WEAK,"仅识别到平台，未核实门店",true)
        if(sources.size>=2)return primary to Proof(Grade.CORROBORATED,sources.joinToString("、")+"一致")
        return primary to Proof(Grade.SINGLE,sources.firstOrNull() ?: "账单商户",id.length<=1)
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
        return original==b.fact(Field.MERCHANT).value || original in platforms &&
            MerchantName.branchFromProduct(b.text.lines(),original)==b.fact(Field.MERCHANT).value
    }
}
