package kapi.core.llm

/** Only OCR output, never native screen text. Common receipt glyph variants from the
 * bundled Chinese recognizer. Digits, currency symbols and Latin payment IDs stay exact. */
object ReceiptOcrScript {
    private val glyphs = ("悅悦輸输機机构构聯联帳账單单詳详當当狀状態态時时間间轉转賬账來来給给發发紅红領领" +
        "額额幣币種种匯汇實实際际應应歸归還还總总餘余錢钱線线銀银儲储戶户" +
        "號号編编碼码訂订購购買买賣卖價价費费稅税優优獎奖勵励積积點点禮礼險险" +
        "務务員员會会頁页開开關关閉闭確确認认錄录備备註注聯联繫系稱称國国華华廣广東东" +
        "豐丰順顺運运遞递郵邮滙汇寶宝掃扫繳缴電电话话網网絡络訊讯車车輛辆騎骑遊游" +
        "飲饮館馆飯饭麵面鮮鲜達达團团餓饿飽饱飾饰裝装藥药醫医療疗學学習习書书選选擇择" +
        "復复製制雲云傳传載载啟启動动驗验證证對对與与為为從从後后這这個个請请" +
        "貼贴鍋锅餅饼餃饺餡馅饅馒餛馄飩饨誤误敗败異异繼继續续暫暂無无獲获結结類类別别").chunked(2)
        .associate { it[0] to it[1] }
    fun normalize(text: String): String = text.map { glyphs[it] ?: it }.joinToString("")
}
