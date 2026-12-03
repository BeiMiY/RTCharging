package com.beitmiy.rtcharging.anker

/**
 * Region table and server routing for Anker cloud.
 *
 * Ported from charker/internal/anker (region.go).
 */
object AnkerRegion {
    const val EU_SERVER = "https://ankerpower-api-eu.anker.com"
    const val COM_SERVER = "https://ankerpower-api.anker.com"
    const val CN_SERVER = "https://aiot-api-cn.anker.com.cn"

    val COM_COUNTRIES = setOf("AR", "AU", "BR", "CA", "MX", "NZ", "US")

    data class Region(val code: String, val name: String)

    val COMMON_REGIONS = listOf(
        Region("CN", "中国大陆"), Region("JP", "日本"), Region("US", "美国"),
        Region("HK", "中国香港"), Region("TW", "中国台湾"), Region("SG", "新加坡"),
        Region("KR", "韩国"), Region("UK", "英国"), Region("DE", "德国"),
    )

    val OTHER_REGIONS = listOf(
        Region("AT", "奥地利"), Region("BE", "比利时"), Region("BG", "保加利亚"),
        Region("HR", "克罗地亚"), Region("CY", "塞浦路斯"), Region("CZ", "捷克"),
        Region("DK", "丹麦"), Region("EE", "爱沙尼亚"), Region("FI", "芬兰"),
        Region("FR", "法国"), Region("GR", "希腊"), Region("HU", "匈牙利"),
        Region("IE", "爱尔兰"), Region("IT", "意大利"), Region("LV", "拉脱维亚"),
        Region("LI", "列支敦士登"), Region("LT", "立陶宛"), Region("LU", "卢森堡"),
        Region("MT", "马耳他"), Region("MC", "摩纳哥"), Region("NL", "荷兰"),
        Region("NO", "挪威"), Region("PL", "波兰"), Region("PT", "葡萄牙"),
        Region("RO", "罗马尼亚"), Region("SK", "斯洛伐克"), Region("SI", "斯洛文尼亚"),
        Region("ES", "西班牙"), Region("SE", "瑞典"), Region("CH", "瑞士"),
        Region("ID", "印尼"), Region("PH", "菲律宾"), Region("TH", "泰国"),
        Region("VN", "越南"), Region("MY", "马来西亚"), Region("IN", "印度"),
        Region("TR", "土耳其"), Region("SA", "沙特"), Region("AE", "阿联酋"),
        Region("IL", "以色列"), Region("MA", "摩洛哥"), Region("ZA", "南非"),
        Region("NG", "尼日利亚"), Region("EG", "埃及"), Region("KE", "肯尼亚"),
        Region("AR", "阿根廷"), Region("CL", "智利"), Region("CO", "哥伦比亚"),
        Region("PE", "秘鲁"), Region("VE", "委内瑞拉"), Region("UY", "乌拉圭"),
        Region("PY", "巴拉圭"), Region("EC", "厄瓜多尔"), Region("BO", "玻利维亚"),
    )

    val ALL_REGIONS = COMMON_REGIONS + OTHER_REGIONS

    fun serverBase(country: String): String = when {
        country == "CN" -> CN_SERVER
        country in COM_COUNTRIES -> COM_SERVER
        else -> EU_SERVER
    }

    fun regionNamed(code: String): AnkerRegion.Region? =
        ALL_REGIONS.firstOrNull { it.code.equals(code, ignoreCase = true) }

    fun isValidPhoneNumber(phone: String): Boolean =
        phone.length == 11 && phone.all { it.isDigit() } && phone.first() == '1'

    fun isValidVerificationCode(code: String): Boolean =
        code.length == 6 && code.all { it.isDigit() }

    fun isValidEmail(email: String): Boolean = email.contains("@") && email.length > 5
}
