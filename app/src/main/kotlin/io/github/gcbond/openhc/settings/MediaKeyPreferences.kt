package io.github.gcbond.openhc.settings

import android.content.Context
import androidx.core.content.edit
import io.github.gcbond.openhc.platform.media.MediaKeyMapping

/**
 * 方向盘、媒体键切歌的开关和按键映射（单独一个 SharedPreferences 文件），默认开。改动即时生效，连接中的下一次
 * 按键就用新映射；开关本身下次连接生效。任意线程可读写。
 *
 * 开：投屏协商时声明按键（手机不选也不影响投屏），车机的媒体键转给手机。关：不声明，媒体键照车机原来的方式处理。
 * [mappings]：车机实际键码 → 发给手机的媒体键码，解决「下一首键发出的是 PLAY_PAUSE」这类键码不匹配。
 */
class MediaKeyPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    /** 源键码 → 目标媒体键码。写入即持久化，读取时解析容错。 */
    var mappings: Map<Int, Int>
        get() = MediaKeyMapping.parse(prefs.getString(KEY_MAPPINGS, "").orEmpty())
        set(value) = prefs.edit { putString(KEY_MAPPINGS, MediaKeyMapping.format(value)) }

    private companion object {
        const val FILE = "openhc-media-keys"
        const val KEY_ENABLED = "enabled"
        const val KEY_MAPPINGS = "mappings"
    }
}
