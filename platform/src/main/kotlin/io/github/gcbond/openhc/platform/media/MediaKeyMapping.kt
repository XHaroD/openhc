package io.github.gcbond.openhc.platform.media

/**
 * 方向盘按键映射：把车机实际发出的键码换成发给手机的媒体键码。纯文本存取、纯逻辑，可在电脑上测。
 *
 * 有些车机的「下一首」物理键发的不是安卓的 NEXT(87)，而是 PLAY_PAUSE(85)、钩键(79) 甚至厂商自定义键码；
 * 映射后 [MediaKeyForwarder] 看到的已经是标准媒体键，手机照常切歌。
 *
 * 格式：`源键码>目标键码;源键码>目标键码`，例如 `79>87;85>87`。解析时跳过非法项；目标键必须是
 * [MediaKeyForwarder.KEY_CODES] 里的标准媒体键，否则手机不认，直接忽略。源键码允许任意正整数（车机自定义键）。
 */
object MediaKeyMapping {

    /** 可映射到的动作，顺序固定给设置页用。 */
    val TARGETS: List<Int> = listOf(
        MediaKeyForwarder.KEYCODE_MEDIA_NEXT,
        MediaKeyForwarder.KEYCODE_MEDIA_PREVIOUS,
        MediaKeyForwarder.KEYCODE_MEDIA_PLAY_PAUSE,
        MediaKeyForwarder.KEYCODE_MEDIA_PLAY,
        MediaKeyForwarder.KEYCODE_MEDIA_PAUSE,
        MediaKeyForwarder.KEYCODE_MEDIA_STOP,
        MediaKeyForwarder.KEYCODE_MEDIA_FAST_FORWARD,
        MediaKeyForwarder.KEYCODE_MEDIA_REWIND,
    )

    /** 键名，例如「下一首(87)」。 */
    fun label(keyCode: Int): String = MediaKeyForwarder.label(keyCode)

    /** 文本 → 映射。重复源键以最后一条为准；非法条目直接丢弃。 */
    fun parse(text: String): Map<Int, Int> {
        if (text.isBlank()) return emptyMap()
        val result = LinkedHashMap<Int, Int>()
        for (entry in text.split(';')) {
            val parts = entry.split('>')
            if (parts.size != 2) continue
            val source = parts[0].trim().toIntOrNull() ?: continue
            val target = parts[1].trim().toIntOrNull() ?: continue
            if (source <= 0 || target !in MediaKeyForwarder.KEY_CODES) continue
            result[source] = target
        }
        return result
    }

    /** 映射 → 文本，顺序与传入的 map 一致。 */
    fun format(mappings: Map<Int, Int>): String =
        mappings.entries.joinToString(";") { "${it.key}>${it.value}" }

    /** 一个实际键码换成目标键码；没配映射就原样返回。 */
    fun target(source: Int, mappings: Map<Int, Int>): Int = mappings[source] ?: source
}
