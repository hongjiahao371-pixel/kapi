package kapi.ledger.auto

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Some bank WebViews keep the account overview accessible behind the detail.
 * Do not split a text stream at a title. Only a complete, last, full-viewport
 * sibling with a real detail header may cover an account overview.
 */
internal object BankDetailLayer {
    private fun bounds(n:AccessibilityNodeInfo)=Rect().also { n.getBoundsInScreen(it) }

    fun select(root:AccessibilityNodeInfo, pkg:String):AccessibilityNodeInfo? {
        val window=bounds(root)
        if(window.isEmpty)return null
        fun safe(n:AccessibilityNodeInfo)=n.isVisibleToUser && !n.isPassword && !n.isEditable &&
            n.packageName?.toString()==pkg && n.windowId==root.windowId
        fun large(box:Rect)=box.width()==window.width() && box.height()>=window.height()*3/4
        fun header(page:AccessibilityNodeInfo, area:Rect):Pair<String,Rect>? {
            var p=page
            repeat(5) {
                if(!safe(p) || bounds(p)!=area)return null
                if(p.childCount!=1) {
                    if(p.childCount !in 2..12)return null
                    val headers=(0 until p.childCount).mapNotNull { i ->
                        val n=p.getChild(i) ?: return null
                        val b=bounds(n)
                        if(!safe(n) || b.top!=area.top || b.width()!=area.width() ||
                            b.height() !in 1..area.height()/6) null
                        else (n.text ?: n.contentDescription)?.toString()?.trim()?.let { it to b }
                    }
                    return headers.singleOrNull()
                }
                p=p.getChild(0) ?: return null
            }
            return null
        }
        var n=root
        var web=false
        repeat(24) {
            if(!safe(n))return root
            if(n.className?.toString()=="android.webkit.WebView")web=true
            if(n.childCount !in 1..12)return root
            val pages=(0 until n.childCount).mapNotNull { i ->
                val child=n.getChild(i) ?: return null
                child.takeIf { it.isVisibleToUser && large(bounds(it)) }
            }
            if(pages.size==1) {
                n=pages.single()
            } else {
                if(!web || pages.size!=2 || n.childCount!=2)return root
                val area=bounds(n)
                val back=header(pages.first(),area) ?: return root
                val front=header(pages.last(),area) ?: return root
                if(back.second!=front.second || back.first !in setOf("账户详情","账户明细","交易明细","明细列表") ||
                    front.first !in setOf("明细","交易详情","明细详情","交易明细详情"))return root
                return pages.last()
            }
        }
        return root
    }
}
