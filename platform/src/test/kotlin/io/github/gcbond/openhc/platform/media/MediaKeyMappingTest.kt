package io.github.gcbond.openhc.platform.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 方向盘按键映射：偏好里的文本格式、非法输入容错、键码替换。 */
class MediaKeyMappingTest {

    @Test
    fun parsesAndFormatsMappings() {
        val text = "79>87;85>87"
        val parsed = MediaKeyMapping.parse(text)
        assertEquals(mapOf(79 to 87, 85 to 87), parsed)
        assertEquals(text, MediaKeyMapping.format(parsed))
    }

    @Test
    fun ignoresInvalidEntries() {
        assertEquals(emptyMap(), MediaKeyMapping.parse(""))
        assertEquals(emptyMap(), MediaKeyMapping.parse("abc;def"))
        assertEquals(mapOf(85 to 87), MediaKeyMapping.parse("79;85>87")) // 跳过非法项，保留合法项
        assertEquals(emptyMap(), MediaKeyMapping.parse("79>24")) // 目标不是媒体键
        assertEquals(emptyMap(), MediaKeyMapping.parse("-1>87")) // 源键码是负数
        assertEquals(mapOf(79 to 87), MediaKeyMapping.parse("79>abc;79>87;oops"))
    }

    @Test
    fun laterEntryWinsForTheSameSource() {
        assertEquals(mapOf(85 to 88), MediaKeyMapping.parse("85>87;85>88"))
    }

    @Test
    fun replacesOnlyMappedKeys() {
        val map = MediaKeyMapping.parse("79>87")
        assertEquals(87, MediaKeyMapping.target(79, map))
        assertEquals(85, MediaKeyMapping.target(85, map))
        assertEquals(87, MediaKeyMapping.target(87, emptyMap()))
    }

    @Test
    fun targetsAreAllStandardMediaKeys() {
        assertTrue(MediaKeyMapping.TARGETS.isNotEmpty())
        assertTrue(MediaKeyMapping.TARGETS.all { it in MediaKeyForwarder.KEY_CODES })
    }
}
