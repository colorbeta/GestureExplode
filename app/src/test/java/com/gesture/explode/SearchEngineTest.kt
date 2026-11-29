package com.gesture.explode

import com.gesture.explode.data.PinyinIndex
import com.gesture.explode.data.SearchItem
import com.gesture.explode.data.SearchItemType
import com.gesture.explode.data.UsageRecord
import com.gesture.explode.domain.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineTest {

    private fun appItem(title: String, pkg: String, aliases: List<String> = emptyList()) = SearchItem(
        title = title,
        subtitle = "",
        pinyinIndex = PinyinIndex.build(title),
        launchData = pkg,
        type = SearchItemType.APP,
        aliases = aliases
    )

    private fun contactItem(name: String, phone: String) = SearchItem(
        title = name,
        subtitle = phone,
        pinyinIndex = PinyinIndex.build(name),
        launchData = phone,
        type = SearchItemType.CONTACT,
        contactId = name,
        phoneNumber = phone
    )

    @Test
    fun polyphoneChineseCharactersMatchAllReadings() {
        val items = listOf(
            appItem("招商银行", "cmb.pb"),
            appItem("汽水音乐", "com.luna.music"),
            appItem("重庆出行", "com.cq.transit"),
            appItem("厦门航空", "com.xiamenair"),
            appItem("我的收藏", "com.fav"),
            contactItem("曾伟", "13800138000")
        )

        val cases = mapOf(
            "zsyh" to "招商银行",
            "zsyx" to "招商银行",
            "qsyy" to "汽水音乐",
            "cq" to "重庆出行",
            "xm" to "厦门航空",
            "wdsc" to "我的收藏",
            "zw" to "曾伟"
        )

        for ((query, expectedTitle) in cases) {
            val results = SearchEngine.filterAndRank(query, items, emptyMap(), smartRankingEnabled = true)
            assertTrue(
                "Query '$query' should match '$expectedTitle', got ${results.map { it.title }}",
                results.any { it.title == expectedTitle }
            )
        }
    }

    @Test
    fun fullPinyinAndMixedInitialsMatch() {
        val items = listOf(
            appItem("豆包", "com.larus.nova"),
            appItem("招商银行", "cmb.pb"),
            appItem("WeChat", "com.tencent.mm", aliases = listOf("wx"))
        )

        val dou = SearchEngine.filterAndRank("dou", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("豆包", dou.firstOrNull()?.title)

        val doubao = SearchEngine.filterAndRank("doubao", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("豆包", doubao.firstOrNull()?.title)

        val zhaoshang = SearchEngine.filterAndRank("zhaoshang", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("招商银行", zhaoshang.firstOrNull()?.title)
    }

    @Test
    fun continuousDigitPromotionAndFormattedPhoneSearch() {
        val items = listOf(
            contactItem("张三", "138 0013 8000"),
            contactItem("李四", "199 1234 5678"),
            appItem("WeChat", "com.tencent.mm")
        )

        assertEquals("13", SearchEngine.tryPromotePrefixToDigits("l", "3", items))
        assertEquals("199", SearchEngine.tryPromotePrefixToDigits("lq", "9", items))

        val phoneHits = SearchEngine.filterAndRank("1380013", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("张三", phoneHits.firstOrNull()?.title)
    }

    @Test
    fun frecencySmartRankingBreaksTiesWithoutOverridingExactMatch() {
        val now = 1_700_000_000_000L
        val weather = appItem("Weather", "com.weather")
        val wechat = appItem("WeChat", "com.tencent.mm")
        val w = appItem("W", "com.exact.w")

        val items = listOf(weather, wechat, w)
        val usage = mapOf(
            wechat.uniqueKey to UsageRecord(count = 25, lastUsedMs = now - 60_000L),
            weather.uniqueKey to UsageRecord(count = 1, lastUsedMs = now - 86_400_000L)
        )

        val ranked = SearchEngine.filterAndRank("w", items, usage, smartRankingEnabled = true, nowMs = now)
        // Exact match "W" stays #1; between "Weather" and "WeChat", frequently used "WeChat" beats "Weather"
        assertEquals("W", ranked[0].title)
        assertEquals("WeChat", ranked[1].title)
        assertEquals("Weather", ranked[2].title)
    }

    @Test
    fun samsungDoNotDisturbMatchesAllInitialsAndPinyin() {
        val dndSetting = SearchItem(
            title = "免打扰 / 勿扰模式",
            subtitle = "",
            pinyinIndex = PinyinIndex.build("免打扰 / 勿扰模式"),
            launchData = "android.settings.ZEN_MODE_SETTINGS",
            type = SearchItemType.SYSTEM_ACTION,
            aliases = listOf("mdr", "mdrms", "wrms", "dnd", "miandarao", "wurao")
        )
        val items = listOf(
            dndSetting,
            appItem("WeChat", "com.tencent.mm")
        )

        for (query in listOf("mdr", "mdrms", "wrms", "wr", "miandarao", "dnd")) {
            val hits = SearchEngine.filterAndRank(query, items, emptyMap(), smartRankingEnabled = true)
            assertEquals("Query '$query' should match Do Not Disturb", dndSetting.title, hits.firstOrNull()?.title)
        }
    }

    @Test
    fun aliasMatchHighlightsSubsequenceLettersAndDropboxMatchesDb() {
        val telegram = appItem("Telegram", "org.telegram.messenger", aliases = listOf("tg", "telegram"))
        val dropbox = appItem("Dropbox", "com.dropbox.android", aliases = listOf("db", "dropbox"))
        val items = listOf(telegram, dropbox)

        val tgHits = SearchEngine.filterAndRank("tg", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("Telegram", tgHits.firstOrNull()?.title)
        assertEquals(
            SearchEngine.TitleHighlight.Indices(setOf(0, 4)),
            SearchEngine.computeTitleHighlightRangeOrSet(telegram, "tg")
        )

        val dbHits = SearchEngine.filterAndRank("db", items, emptyMap(), smartRankingEnabled = true)
        assertEquals("Dropbox", dbHits.firstOrNull()?.title)
        assertEquals(
            SearchEngine.TitleHighlight.Indices(setOf(0, 4)),
            SearchEngine.computeTitleHighlightRangeOrSet(dropbox, "db")
        )
    }
}
