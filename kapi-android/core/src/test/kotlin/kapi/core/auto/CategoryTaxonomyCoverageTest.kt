package kapi.core.auto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Audit the built-in decisions *before* personal rules or learned overrides.
 *
 * LedgerRepository seeds active expense children from CategoryRules.minors. Require a
 * labelled example for each of them, including the specific fees under 其他. Old
 * 购物/宠物 and 娱乐/旅行 rows are retained for historical entries only. Income has
 * no child categories. Its 其他 is a manual choice, never a guess for an unknown payer.
 */
class CategoryTaxonomyCoverageTest {
    // One independent payee per default expense major. Include both kinds of 通讯.
    private val merchants = mapOf(
        "明月馄饨店" to "餐饮/正餐",
        "北京地铁" to "交通/公共交通",
        "纪梵希服饰店" to "购物/服饰",
        "恒康物业" to "居住/物业",
        "网易游戏" to "娱乐/游戏",
        "同仁堂大药房" to "医疗/药品",
        "学而思培训学校" to "教育/培训",
        "中国电信" to "通讯/话费",
        "顺丰速递" to "通讯/快递",
        "全家便利店" to "日用/便利店",
        "芳芳鲜花礼品店" to "人情/礼物",
        "和风软件服务有限公司" to "其他/软件服务",
        "星空儿童乐园" to "育儿/亲子游玩",
        "如家酒店" to "旅行/酒店住宿",
        "萌宠宠物医院" to "宠物/宠物医疗",
        "华悦印刷有限公司" to null,
    )

    private val cases by lazy {
        Json.parseToJsonElement(requireNotNull(javaClass.getResource("/category-cases.json")).readText())
            .jsonArray.map { it.jsonObject }
    }

    @Test fun everyActiveLeafHasLabelledEvidence() {
        val expenses = mutableSetOf<String>()
        val incomes = mutableSetOf<String>()
        for (c in cases) {
            val expected = c.getValue("expected").jsonPrimitive.contentOrNull ?: continue
            val income = c.getValue("income").jsonPrimitive.boolean
            if (income) incomes += expected else if ('/' in expected) expenses += expected
        }
        val majors = CategoryRules.majors(income = false).toSet()
        assertEquals(majors, merchants.values.filterNotNull().map { it.substringBefore('/') }.toSet())
        assertEquals(majors.flatMap { major -> CategoryRules.minors(major).map { "$major/$it" } }.toSet(), expenses)
        assertEquals(CategoryRules.majors(income = true).toSet(), incomes)
        assertEquals(setOf("工资", "奖金", "兼职", "理财", "报销", "退款", "红包"), incomes)
        assertNull(CategoryRules.classify("某公司", "商品说明 其他收入", income = true))
    }

    @Test fun paymentRouteCannotChangeAnyLabelledDecision() {
        val paymentField = Regex("""(?m)^(?:支付方式|付款方式)[：: ]+.*$""")
        for (c in cases) {
            val merchant = c.getValue("merchant").jsonPrimitive.content
            val income = c.getValue("income").jsonPrimitive.boolean
            val expected = c.getValue("expected").jsonPrimitive.contentOrNull
            val raw = c.getValue("raw").jsonPrimitive.content.replace(paymentField, "").trim()
            // Exercise negative cases too. A funding label must not turn a formerly
            // unclassified row into a purchase or hide a warning in the original text.
            for (route in listOf("支付方式 零钱通", "付款方式 余额宝", "支付方式 云闪付", "付款方式 交通银行信用卡")) {
                val actual = CategoryRules.classify(merchant, "$raw\n$route", income)?.text
                assertEquals("${c.getValue("name")} / $route", expected, actual)
            }
        }
    }

    @Test fun bankIncomeRequiresPurposeNotJustAnIncomingPayment() {
        val purposes = mapOf(
            "工资代发" to "工资", "年终奖金" to "奖金", "稿费" to "兼职",
            "结息" to "理财", "差旅报销" to "报销", "退货" to "退款",
            "银行转账" to null, "其他收入" to null, "支付宝" to null,
        )
        for ((memo, expected) in purposes) {
            val evidence = BankReceipt.categoryEvidence(memo, "INCOME")
            assertEquals(memo, expected, CategoryRules.classify("某公司", evidence, true)?.text)
        }
    }

    @Test fun explicitPayeeIsConsistentAcrossWalletsUnionPayAndBankMemos() {
        for ((merchant, expected) in merchants) {
            val union = requireNotNull(UnionPayReceipt.read(
                """
                    银联交易详情
                    -¥12.34
                    收款方 $merchant
                    卡号 交通银行信用卡(1234)
                    交易时间 2026-12-10 12:00:00
                    订单金额 12.34
                    交易类别 消费
                    受理网络 银联
                """.trimIndent()
            )) { merchant }
            assertEquals(merchant, union.merchant)
            val inputs = mapOf(
                "微信" to "账单详情\n$merchant\n-12.34\n商品说明 商户消费\n支付方式 零钱通",
                "支付宝" to "账单详情\n$merchant\n-12.34\n商品 商户消费\n付款方式 余额宝",
                "云闪付" to union.text,
                "银行消费" to BankReceipt.categoryEvidence("消费", "EXPENSE"),
                "银行快捷支付" to BankReceipt.categoryEvidence("支付宝快捷支付", "EXPENSE"),
            )
            for ((source, text) in inputs) {
                assertEquals("$source / $merchant", expected, CategoryRules.classify(merchant, text, false)?.text)
            }
        }
    }

    @Test fun evaluateAllProductsAcrossSplitMixedAndReversedFields() {
        for (second in listOf("商品\n猫粮","商品：猫粮")) {
            val page="商品说明\n蓝牙耳机\n$second\n支付时间\n2026-11-01 12:01:23"
            for (raw in listOf(page,page.lines().reversed().joinToString("\n"))) {
                assertNull(raw,CategoryRules.classify("京东",raw,false))
                assertEquals("购物/数码",CategoryRules.classify("京东",raw.replace("猫粮","蓝牙耳机"),false)?.text)
            }
        }
    }

    @Test fun personalTransfersMixedPurchasesAndPromotionsAreNotPayeeEvidence() {
        for (income in listOf(false, true)) {
            assertNull(CategoryRules.classify("柠檬茶", "对方账户 柠檬茶\n账单分类 转账红包", income))
            assertNull(CategoryRules.classify("某商户", "付款方式 交通银行信用卡\n优惠信息 咖啡券", income))
            assertEquals(if (income) "红包" else "人情/红包",
                CategoryRules.classify("小明", "红包说明 生日红包", income)?.text)
        }
        assertNull(CategoryRules.classify("某店", "商品说明 猫粮+耳机", false))
        assertEquals("购物/家电", CategoryRules.classify("京东", "商品说明 带运费险的电饭煲", false)?.text)
    }
}
