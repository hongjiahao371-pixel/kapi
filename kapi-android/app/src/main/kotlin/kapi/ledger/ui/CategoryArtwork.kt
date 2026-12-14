package kapi.ledger.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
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
import androidx.compose.ui.unit.sp
import kapi.ledger.R

/** Original native illustrations, independent of the device's emoji font. No ledger fields are rewritten. */
internal object CategoryArt {
    private val byName: Map<String, Int> = buildMap {
        fun names(drawable: Int, vararg names: String) { names.forEach { put(it, drawable) } }
        names(R.drawable.cat_art_bowl, "餐饮", "晚餐")
        names(R.drawable.cat_art_dumpling, "早餐")
        names(R.drawable.cat_art_lunch, "正餐", "午餐", "简餐", "小吃")
        names(R.drawable.cat_art_hotpot, "火锅")
        names(R.drawable.cat_art_bread, "烘焙")
        names(R.drawable.cat_art_cookie, "零食")
        names(R.drawable.cat_art_tea, "咖啡茶饮", "奶茶")
        names(R.drawable.cat_art_coffee, "咖啡")
        names(R.drawable.cat_art_beer, "酒水")
        names(R.drawable.cat_art_scooter, "外卖")
        names(R.drawable.cat_art_fruit, "水果")
        names(R.drawable.cat_art_cake, "甜品")
        names(R.drawable.cat_art_leaf, "做饭食材", "保健")
        names(R.drawable.cat_art_car, "交通")
        names(R.drawable.cat_art_taxi, "打车")
        names(R.drawable.cat_art_bus, "公共交通")
        names(R.drawable.cat_art_bike, "共享单车")
        names(R.drawable.cat_art_train, "地铁", "火车")
        names(R.drawable.cat_art_plane, "飞机")
        names(R.drawable.cat_art_fuel, "加油")
        names(R.drawable.cat_art_parking, "停车")
        names(R.drawable.cat_art_wrench, "车辆保养", "兼职")
        names(R.drawable.cat_art_road, "过路费")
        names(R.drawable.cat_art_bag, "购物")
        names(R.drawable.cat_art_monitor, "数码")
        names(R.drawable.cat_art_shirt, "服饰")
        names(R.drawable.cat_art_plug, "家电")
        names(R.drawable.cat_art_lipstick, "美妆")
        names(R.drawable.cat_art_bottle, "母婴", "奶粉尿布")
        names(R.drawable.cat_art_book, "图书", "培训")
        names(R.drawable.cat_art_sofa, "家居")
        names(R.drawable.cat_art_cigarette, "烟酒")
        names(R.drawable.cat_art_recycle, "二手", "二手买卖", "退款")
        names(R.drawable.cat_art_house, "居住", "住房", "生活费")
        names(R.drawable.cat_art_bulb, "水电燃气")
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
        names(R.drawable.cat_art_phone, "通讯")
        names(R.drawable.cat_art_signal, "话费")
        names(R.drawable.cat_art_parcel, "快递", "运费")
        names(R.drawable.cat_art_lotion, "日用")
        names(R.drawable.cat_art_cart, "超市")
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
        names(R.drawable.cat_art_envelope, "红包")
        names(R.drawable.cat_art_coins, "资金往来", "报销", "利息")
        names(R.drawable.cat_art_card, "还款")
        names(R.drawable.cat_art_handshake, "人情往来")
        names(R.drawable.cat_art_question, "其他", "其他支出", "其他收入")
        names(R.drawable.cat_art_siren, "罚款")
        names(R.drawable.cat_art_receipt, "手续费")
        names(R.drawable.cat_art_laptop, "软件服务")
        names(R.drawable.cat_art_briefcase, "工资", "职业收入")
        names(R.drawable.cat_art_trophy, "奖金")
        names(R.drawable.cat_art_chart, "理财")
        names(R.drawable.cat_art_clover, "好运收入")
    }

    @DrawableRes fun resource(name: String?): Int? =
        name?.trim()?.substringAfterLast('/')?.trim()?.let(byName::get)
}

/** Explicit custom glyphs win; unknown custom names retain the existing first-character fallback. */
@Composable
internal fun CategoryArtwork(name: String?, icon: String? = null, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val resource = if (icon.isNullOrBlank()) CategoryArt.resource(name) else null
    if (resource != null) {
        Image(painterResource(resource), contentDescription = null, modifier = modifier.size(size))
    } else {
        val glyph = icon?.takeIf { it.isNotBlank() } ?: CategoryEmoji.glyphOf(name)
        if (glyph != null) Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Text(glyph, fontSize = (size.value * .72f).sp, textAlign = TextAlign.Center, maxLines = 1)
        }
        else Icon(Icons.Outlined.MoreHoriz, contentDescription = null, tint = InkSoft, modifier = modifier.size(size))
    }
}
