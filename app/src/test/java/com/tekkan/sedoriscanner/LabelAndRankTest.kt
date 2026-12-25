package com.tekkan.sedoriscanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelAndRankTest {
    @Test fun realLabels() { // 実物の値札4枚
        assertEquals(BookoffLabel("0017140962", 550), BookoffLabel.parse("00171409620000550"))
        assertEquals(BookoffLabel("0001011116", 693), BookoffLabel.parse("00010111160000693"))
        assertEquals(BookoffLabel("0001412792", 792), BookoffLabel.parse("00014127920000792"))
        assertEquals(BookoffLabel("0001230969", 990), BookoffLabel.parse("000123096900009902"))
        assertNull(BookoffLabel.parse("4943674178773"))
    }

    @Test fun jan() {
        assertEquals("4943674178773", BookoffLabel.findJan("規格品番 WPCR15708\n JAN\n\t4943674178773\n"))
        assertNull(BookoffLabel.findJan("JAN 49436741787731"))
    }

    private fun item(asin: String, rank: Int?) = """{"asin":"$asin","salesRanks":[{"marketplaceId":"A1VC38T7YXB528"""" +
        (rank?.let { ""","displayGroupRanks":[{"websiteDisplayGroup":"music","title":"ミュージック","rank":$it}],
            "classificationRanks":[{"classificationId":"1","title":"ハウス","rank":12}]""" } ?: "") + "}]}"

    @Test fun rank() {
        val j = JSONObject("""{"items":[${item("A", 9000)},${item("B", 500)},${item("C", null)}]}""")
        assertEquals(9000, AmazonClient.pick(j, "A")?.rank)
        assertEquals(AmazonRank("B", "ミュージック", 500, "ハウス", 12), AmazonClient.pick(j, null))
        assertEquals("B", AmazonClient.pick(j, "C")?.asin)
        assertNull(AmazonClient.pick(JSONObject("""{"items":[]}"""), null))
        assertNull(AmazonClient.pick(JSONObject("""{"items":[${item("C", null)}]}"""), null)?.rank)
    }
}
