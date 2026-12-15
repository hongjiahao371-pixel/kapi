package kapi.ledger.ui

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import kapi.ledger.R

/** Single-color native symbols, independent of the device's emoji font. No ledger fields are rewritten. */
internal object CategoryArt {
    private val byName: Map<String, Int> = buildMap {
        fun names(drawable: Int, vararg names: String) { names.forEach { put(it, drawable) } }
        names(R.drawable.cat_art_basket, "买菜", "生鲜", "菜市场", "买菜做饭")
        names(R.drawable.cat_art_dumpling, "小吃", "饺子")
        names(R.drawable.cat_art_reimburse, "报销")
        names(R.drawable.cat_art_interest, "利息", "分红")
        names(R.drawable.cat_art_health, "保健", "健康")
        names(R.drawable.cat_art_parttime, "兼职")
        names(R.drawable.cat_art_refund, "退款", "退货退款")
        names(R.drawable.cat_art_wallet, "生活费", "零花钱")
        names(R.drawable.cat_art_transfer, "转账", "划转")
        names(R.drawable.cat_art_income, "收入", "收款")
        names(R.drawable.cat_art_water, "水费")
        names(R.drawable.cat_art_gas, "燃气费", "天然气")
        names(R.drawable.cat_art_bowl, "餐饮", "晚餐", "餐饮美食")
        names(R.drawable.cat_art_breakfast, "早餐")
        names(R.drawable.cat_art_lunch, "正餐", "午餐", "简餐")
        names(R.drawable.cat_art_hotpot, "火锅")
        names(R.drawable.cat_art_bread, "烘焙")
        names(R.drawable.cat_art_cookie, "零食")
        names(R.drawable.cat_art_tea, "咖啡茶饮", "奶茶")
        names(R.drawable.cat_art_coffee, "咖啡")
        names(R.drawable.cat_art_beer, "酒水")
        names(R.drawable.cat_art_scooter, "外卖")
        names(R.drawable.cat_art_fruit, "水果")
        names(R.drawable.cat_art_cake, "甜品")
        names(R.drawable.cat_art_leaf, "做饭食材", "蔬菜")
        names(R.drawable.cat_art_car, "交通", "交通出行")
        names(R.drawable.cat_art_taxi, "打车", "网约车")
        names(R.drawable.cat_art_bus, "公共交通")
        names(R.drawable.cat_art_bike, "共享单车", "骑行")
        names(R.drawable.cat_art_train, "地铁", "火车")
        names(R.drawable.cat_art_plane, "飞机")
        names(R.drawable.cat_art_fuel, "加油")
        names(R.drawable.cat_art_parking, "停车")
        names(R.drawable.cat_art_wrench, "车辆保养", "汽车保养")
        names(R.drawable.cat_art_road, "过路费")
        names(R.drawable.cat_art_bag, "购物", "网购")
        names(R.drawable.cat_art_monitor, "数码")
        names(R.drawable.cat_art_shirt, "服饰")
        names(R.drawable.cat_art_plug, "家电")
        names(R.drawable.cat_art_lipstick, "美妆")
        names(R.drawable.cat_art_bottle, "母婴", "奶粉尿布")
        names(R.drawable.cat_art_book, "图书", "培训")
        names(R.drawable.cat_art_sofa, "家居")
        names(R.drawable.cat_art_cigarette, "烟酒")
        names(R.drawable.cat_art_recycle, "二手", "二手买卖")
        names(R.drawable.cat_art_house, "居住", "住房")
        names(R.drawable.cat_art_bulb, "水电燃气", "电费", "水电费")
        names(R.drawable.cat_art_key, "房租")
        names(R.drawable.cat_art_building, "物业")
        names(R.drawable.cat_art_globe, "宽带")
        names(R.drawable.cat_art_controller, "娱乐", "休闲娱乐", "游戏", "数字娱乐")
        names(R.drawable.cat_art_movie, "电影")
        names(R.drawable.cat_art_mic, "演出")
        names(R.drawable.cat_art_tv, "会员")
        names(R.drawable.cat_art_dumbbell, "运动健身")
        names(R.drawable.cat_art_dice, "桌游")
        names(R.drawable.cat_art_tent, "线下娱乐")
        names(R.drawable.cat_art_vase, "收藏爱好")
        names(R.drawable.cat_art_suitcase, "旅行")
        names(R.drawable.cat_art_beach, "旅游度假")
        names(R.drawable.cat_art_hotel, "酒店住宿")
        names(R.drawable.cat_art_ticket, "景点门票")
        names(R.drawable.cat_art_hospital, "医疗", "医疗健康", "儿童医疗")
        names(R.drawable.cat_art_pill, "药品")
        names(R.drawable.cat_art_tooth, "口腔")
        names(R.drawable.cat_art_shield, "保险", "保险理财")
        names(R.drawable.cat_art_cap, "教育", "学习办公")
        names(R.drawable.cat_art_school, "学费", "幼教学费")
        names(R.drawable.cat_art_pencil, "书籍文具")
        names(R.drawable.cat_art_paper, "考试")
        names(R.drawable.cat_art_phone, "通讯", "通信")
        names(R.drawable.cat_art_signal, "话费", "手机充值")
        names(R.drawable.cat_art_parcel, "快递", "运费")
        names(R.drawable.cat_art_lotion, "日用")
        names(R.drawable.cat_art_cart, "超市", "商超")
        names(R.drawable.cat_art_store, "便利店", "经营收入")
        names(R.drawable.cat_art_soap, "个护")
        names(R.drawable.cat_art_scissors, "个护服务")
        names(R.drawable.cat_art_broom, "清洁")
        names(R.drawable.cat_art_tissue, "生活用品")
        names(R.drawable.cat_art_teddy, "育儿", "玩具绘本", "潮玩")
        names(R.drawable.cat_art_carousel, "亲子游玩")
        names(R.drawable.cat_art_cat, "宠物")
        names(R.drawable.cat_art_tin, "口粮", "宠物食品")
        names(R.drawable.cat_art_ball, "宠物用品")
        names(R.drawable.cat_art_paw, "宠物医疗")
        names(R.drawable.cat_art_bath, "宠物服务")
        names(R.drawable.cat_art_gift, "人情", "礼物")
        names(R.drawable.cat_art_envelope, "红包", "收红包", "发红包")
        names(R.drawable.cat_art_coins, "资金往来")
        names(R.drawable.cat_art_card, "还款")
        names(R.drawable.cat_art_handshake, "人情往来")
        names(R.drawable.cat_art_question, "其他", "其他支出", "其他收入")
        names(R.drawable.cat_art_siren, "罚款")
        names(R.drawable.cat_art_receipt, "手续费")
        names(R.drawable.cat_art_laptop, "软件服务")
        names(R.drawable.cat_art_briefcase, "工资", "职业收入", "工资薪金")
        names(R.drawable.cat_art_trophy, "奖金")
        names(R.drawable.cat_art_chart, "理财")
        names(R.drawable.cat_art_clover, "好运收入")
    }

    internal val supportedNames: Set<String> get() = byName.keys

    @DrawableRes fun resource(name: String?): Int? =
        name?.substringAfterLast('/')?.substringAfterLast('／')?.trim()?.let(byName::get)
}

// Mirrored cubic pairs meet the straight edges at zero curvature.
// Use relative coordinates so the picker, editor and ledger share one outline.
internal val categoryShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val r = size.minDimension
    val edge = .39f * r
    val shoulder = .23f * r
    val diagonal = .081f * r
    val tangent = 2 * diagonal
    moveTo(edge, 0f)
    lineTo(w - edge, 0f)
    cubicTo(w - shoulder, 0f, w - tangent, 0f, w - diagonal, diagonal)
    cubicTo(w, tangent, w, shoulder, w, edge)
    lineTo(w, h - edge)
    cubicTo(w, h - shoulder, w, h - tangent, w - diagonal, h - diagonal)
    cubicTo(w - tangent, h, w - shoulder, h, w - edge, h)
    lineTo(edge, h)
    cubicTo(shoulder, h, tangent, h, diagonal, h - diagonal)
    cubicTo(0f, h - tangent, 0f, h - shoulder, 0f, h - edge)
    lineTo(0f, edge)
    cubicTo(0f, shoulder, 0f, tangent, diagonal, diagonal)
    cubicTo(tangent, 0f, shoulder, 0f, edge, 0f)
    close()
}

internal enum class CategoryHue(val color: Color) {
    Orange(Color(0xFFF38A28)),
    Blue(Color(0xFF007AFF)),
    Purple(Color(0xFFAF52DE)),
    Indigo(Color(0xFF5856D6)),
    Green(Color(0xFF37AD68)),
    Red(Color(0xFFFF3B30)),
    Rose(Color(0xFFFF375F)),
    Teal(Color(0xFF00A4AF)),
    Brown(Color(0xFFA15C34)),
    Gray(Color(0xFF747984)),
    Amber(Color(0xFFF3962D)),
    Azure(Color(0xFF087DFE)),
}

internal fun categoryHue(resource: Int?): CategoryHue = when (resource) {
    R.drawable.cat_art_house -> CategoryHue.Amber
    R.drawable.cat_art_phone -> CategoryHue.Azure
    R.drawable.cat_art_bowl, R.drawable.cat_art_breakfast, R.drawable.cat_art_bread,
    R.drawable.cat_art_beer, R.drawable.cat_art_dumpling, R.drawable.cat_art_cake,
    R.drawable.cat_art_key, R.drawable.cat_art_bulb,
    R.drawable.cat_art_building, R.drawable.cat_art_taxi, R.drawable.cat_art_trophy,
    R.drawable.cat_art_bottle, R.drawable.cat_art_carousel, R.drawable.cat_art_coins -> CategoryHue.Orange
    R.drawable.cat_art_car, R.drawable.cat_art_signal,
    R.drawable.cat_art_transfer, R.drawable.cat_art_bus, R.drawable.cat_art_plane,
    R.drawable.cat_art_parking, R.drawable.cat_art_water, R.drawable.cat_art_monitor,
    R.drawable.cat_art_laptop, R.drawable.cat_art_suitcase, R.drawable.cat_art_card,
    R.drawable.cat_art_briefcase -> CategoryHue.Blue
    R.drawable.cat_art_bag, R.drawable.cat_art_shirt, R.drawable.cat_art_lipstick,
    R.drawable.cat_art_book, R.drawable.cat_art_sofa, R.drawable.cat_art_ticket,
    R.drawable.cat_art_tv, R.drawable.cat_art_dice, R.drawable.cat_art_vase,
    R.drawable.cat_art_beach, R.drawable.cat_art_mic -> CategoryHue.Purple
    R.drawable.cat_art_controller, R.drawable.cat_art_movie, R.drawable.cat_art_train,
    R.drawable.cat_art_dumbbell, R.drawable.cat_art_school, R.drawable.cat_art_hotel,
    R.drawable.cat_art_plug, R.drawable.cat_art_pencil, R.drawable.cat_art_paper -> CategoryHue.Indigo
    R.drawable.cat_art_cap, R.drawable.cat_art_basket, R.drawable.cat_art_fruit,
    R.drawable.cat_art_leaf, R.drawable.cat_art_clover, R.drawable.cat_art_chart,
    R.drawable.cat_art_health, R.drawable.cat_art_interest, R.drawable.cat_art_income,
    R.drawable.cat_art_recycle, R.drawable.cat_art_refund, R.drawable.cat_art_tent,
    R.drawable.cat_art_bike -> CategoryHue.Green
    R.drawable.cat_art_envelope, R.drawable.cat_art_siren, R.drawable.cat_art_fuel,
    R.drawable.cat_art_hotpot, R.drawable.cat_art_lunch, R.drawable.cat_art_scooter,
    R.drawable.cat_art_cigarette -> CategoryHue.Red
    R.drawable.cat_art_hospital, R.drawable.cat_art_gift, R.drawable.cat_art_pill,
    R.drawable.cat_art_tooth, R.drawable.cat_art_gas, R.drawable.cat_art_teddy,
    R.drawable.cat_art_cookie -> CategoryHue.Rose
    R.drawable.cat_art_lotion, R.drawable.cat_art_cart, R.drawable.cat_art_store,
    R.drawable.cat_art_soap, R.drawable.cat_art_scissors, R.drawable.cat_art_tissue,
    R.drawable.cat_art_broom, R.drawable.cat_art_bath, R.drawable.cat_art_globe,
    R.drawable.cat_art_shield, R.drawable.cat_art_reimburse -> CategoryHue.Teal
    R.drawable.cat_art_cat, R.drawable.cat_art_tin, R.drawable.cat_art_ball,
    R.drawable.cat_art_paw, R.drawable.cat_art_parcel, R.drawable.cat_art_coffee,
    R.drawable.cat_art_tea, R.drawable.cat_art_wallet, R.drawable.cat_art_handshake,
    R.drawable.cat_art_receipt -> CategoryHue.Brown
    else -> CategoryHue.Gray
}

/** Charts supply their own ink to match the legend. Other surfaces use the same tile for every alias. */
@Composable
internal fun CategoryArtwork(name: String?, icon: String? = null, modifier: Modifier = Modifier,
    size: Dp = 24.dp, tint: Color = Color.Unspecified) {
    val resource = if (icon.isNullOrBlank()) CategoryArt.resource(name) else null
    val chart = tint != Color.Unspecified
    val glyph = if (resource == null) icon?.takeIf { it.isNotBlank() } ?: CategoryEmoji.glyphOf(name) else null
    val background = when {
        chart -> Modifier
        glyph == null -> Modifier.background(categoryHue(resource).color, categoryShape)
        else -> Modifier.background(if (LocalKapiDark.current) Color(0xFF35353A) else Color(0xFFF1F1F6), categoryShape)
    }
    val mark = if (chart) size else size * .675f
    val symbol = if (chart) tint else Color.White
    Box(modifier.size(size).then(background), contentAlignment = Alignment.Center) {
        when {
            resource != null -> Icon(painterResource(resource), null, Modifier.size(mark), tint = symbol)
            glyph != null -> {
                val font = with(LocalDensity.current) { (mark * .88f).toSp() }
                Text(glyph, fontSize = font, lineHeight = font, textAlign = TextAlign.Center, maxLines = 1)
            }
            else -> Icon(Icons.Outlined.MoreHoriz, null, Modifier.size(mark), tint = symbol)
        }
    }
}
