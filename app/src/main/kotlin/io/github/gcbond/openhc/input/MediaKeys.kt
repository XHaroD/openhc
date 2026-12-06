package io.github.gcbond.openhc.input

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import io.github.gcbond.openhc.core.hisight.HiSightInput
import io.github.gcbond.openhc.core.session.SessionAction
import io.github.gcbond.openhc.core.session.SessionOutput
import io.github.gcbond.openhc.platform.log.Log
import io.github.gcbond.openhc.platform.media.MediaKeyForwarder
import io.github.gcbond.openhc.platform.media.MediaKeyMapping
import io.github.gcbond.openhc.platform.media.MediaKeySession
import io.github.gcbond.openhc.settings.MediaKeyPreferences

/**
 * 车机的方向盘、媒体键转给手机（全进程唯一；有线和无线同时只有一个连接）。日志标签 `OpenHC-Keys`。
 *
 * 两个入口共用一个 [MediaKeyForwarder]（配对按下抬起、去掉重复）：
 * - **前台窗口**：主界面先把按键交给 [onWindowKey]，是媒体键、又有能发键的连接就吃掉并转给手机；
 * - **媒体按钮会话**（[MediaKeySession]）：补本应用不在前台（例如回到车机桌面）的情况。只在「按键已就绪」且
 *   「我们替手机拿着媒体焦点」时存在；长期失去媒体焦点（车机收音机等）、手机放弃焦点、连接结束时关掉，
 *   方向盘键交还车机。
 *
 * 连接这边：手机选回了按键、接受了 PLAY 后调 [ready]，收尾时调 [gone]；音频焦点的变化经 [mediaFocus] 报进来
 * （可以早于 [ready]）。公开方法任意线程可调，状态都在主线程上改；[onWindowKey] 只在主线程上调。
 */
object MediaKeys {
    private const val TAG = "OpenHC-Keys"

    /** 一次连接：[label] 用于日志，[send] 把一个按键投到协议线程上发出（不阻塞，主线程上调用）。 */
    class Target(val label: String, val send: (HiSightInput.Key) -> Unit) {
        internal var keysReady = false
        internal var mediaFocus = false
        internal var retired = false
    }

    private val main = Handler(Looper.getMainLooper())

    // 以下只在主线程上访问。
    private val forwarder = MediaKeyForwarder()
    private var appContext: Context? = null
    private var target: Target? = null
    private var session: MediaKeySession? = null

    /** 车机实际键码 → 发给手机的媒体键码，来自设置页；只在主线程上读写。 */
    private var mappings: Map<Int, Int> = emptyMap()

    /** 设置页正在录入按键时非空：任意键（返回键除外）交给它，不转给手机。 */
    private var capture: ((Int) -> Unit)? = null

    /**
     * 设置页改了按键映射后调用：重新读偏好并立即生效。连接中下一次按键就按新映射走，不用重连。
     */
    fun refreshMappings(context: Context) {
        val loaded = MediaKeyPreferences(context).mappings
        main.post {
            mappings = loaded
            val text = if (loaded.isEmpty()) "已清空" else loaded.entries.joinToString { "${it.key}→${it.value}" }
            Log.i(TAG, "按键映射：$text")
        }
    }

    /**
     * 设置页开始录入按键：这之后的按键不转给手机，回调把实际键码交给设置页。
     *
     * 录入通常在断开连接时做，这时没有媒体按钮会话；部分车机（例如零跑）的方向盘键不派给前台窗口，
     * 只派给媒体会话，导致录入时按键无处可去。所以录入期间强制保持一个会话，并借设置页的 context
     * 初始化 [appContext]（以前只有连接就绪时才设，断开后录入是空的）。
     */
    fun beginCapture(context: Context, onKey: (Int) -> Unit) {
        val app = context.applicationContext ?: context
        main.post {
            if (appContext == null) appContext = app
            capture = onKey
            Log.i(TAG, "开始录入方向盘按键：请按一下要设置的键（返回键除外）")
            updateSession("录入按键")
        }
    }

    /** 设置页结束录入（保存或取消）。 */
    fun cancelCapture() {
        main.post {
            if (capture != null) {
                capture = null
                Log.i(TAG, "结束录入方向盘按键")
                updateSession("录入结束")
            }
        }
    }

    /** 这次连接可以发键了（手机选回了按键事件、接受了 PLAY）。 */
    fun ready(context: Context, target: Target) {
        val app = context.applicationContext ?: context
        main.post {
            if (target.retired) return@post
            appContext = app
            mappings = MediaKeyPreferences(app).mappings
            this.target?.takeIf { it !== target }?.let {
                Log.w(TAG, "上一个连接（${it.label}）没报结束，按已结束处理")
                forwarder.ready = false
            }
            this.target = target
            target.keysReady = true
            forwarder.ready = true
            Log.i(TAG, "按键已就绪（${target.label}）：方向盘、媒体键转给手机；替手机拿着媒体焦点：${yesNo(target.mediaFocus)}")
            updateSession("按键就绪")
        }
    }

    /** 连接收尾：不再转键，关掉媒体按钮会话。可重复调用。 */
    fun gone(target: Target) {
        main.post {
            target.retired = true
            target.keysReady = false
            target.mediaFocus = false
            if (this.target !== target) return@post
            this.target = null
            forwarder.ready = false
            Log.i(TAG, "按键停用（${target.label}）：连接结束，媒体键交还车机")
            updateSession("连接结束")
        }
    }

    /** 我们是不是在替手机拿着媒体焦点（音频焦点控制报来的变化）。 */
    fun mediaFocus(target: Target, held: Boolean) {
        main.post {
            if (target.retired || target.mediaFocus == held) return@post
            target.mediaFocus = held
            if (this.target !== target) return@post
            Log.i(TAG, "替手机拿着媒体焦点：${yesNo(held)}（${target.label}）")
            updateSession(if (held) "拿到媒体焦点" else "媒体焦点放掉了")
        }
    }

    /** 投屏参数协商完了（任意线程）：记一行这次能不能转键。 */
    fun negotiated(target: Target, declared: Boolean, keyInput: Boolean) {
        when {
            !declared -> Log.i(TAG, "（${target.label}）设置里关了方向盘切歌，这次没声明按键")
            keyInput -> Log.i(TAG, "（${target.label}）手机选回了按键事件，手机接受 PLAY 后开始转键")
            else -> Log.w(TAG, "（${target.label}）手机没选回按键事件或没给回控端口：这次方向盘切歌不可用，投屏照常")
        }
    }

    /**
     * 协议线程上把一个按键交给会话（[send] 是会话的 sendInput），写一行发出了多少字节。不合法或顺序不对只记日志、
     * 不影响连接。不走触摸那条路：那边按触摸是否就绪放行，出错还会清掉触摸状态。
     */
    fun sendNow(label: String, key: HiSightInput.Key, send: (HiSightInput) -> List<SessionOutput>): List<SessionOutput> {
        val what = "${if (key.action == HiSightInput.Key.Action.DOWN) "按下" else "抬起"} ${MediaKeyForwarder.label(key.keyCode)}"
        return try {
            val outputs = send(key)
            val bytes = outputs.sumOf { (it as? SessionAction.Write)?.bytes?.size ?: 0 }
            if (bytes > 0) {
                Log.i(TAG, "（$label）回控连接写出按键包：$what，$bytes 字节")
            } else {
                Log.w(TAG, "（$label）$what 没发出：回控连接还没就绪或会话已结束")
            }
            outputs
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "（$label）$what 没发出：${e.message}")
            emptyList()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "（$label）$what 没发出：${e.message}")
            emptyList()
        }
    }

    /**
     * 主界面收到的按键（主线程，在交给界面之前）。返回 true 表示吃掉了（转给了手机，或是已转过的按键的后续），
     * 调用方不要再往下派；返回 false 照常处理。
     */
    fun onWindowKey(event: KeyEvent): Boolean {
        val capturing = capture
        if (capturing != null) {
            // 返回键留给系统关掉录入弹框，其余键统吃掉（按下时回调），不让手机收到。
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                Log.i(TAG, "录入收到键 ${event.keyCode}（${MediaKeyMapping.label(event.keyCode)}），来自前台窗口")
                capturing(event.keyCode)
            }
            return true
        }
        if (MediaKeyMapping.target(event.keyCode, mappings) !in MediaKeyForwarder.KEY_CODES) return false
        return handle(event, MediaKeyForwarder.Source.WINDOW)
    }

    // ---------------- 主线程 ----------------

    private fun handle(event: KeyEvent, source: MediaKeyForwarder.Source): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        val mapped = MediaKeyMapping.target(event.keyCode, mappings)
        if (mapped !in MediaKeyForwarder.KEY_CODES) return false
        val result = forwarder.onKey(mapped, down, event.repeatCount, event.eventTime)
        if (event.repeatCount == 0) {
            val name = if (mapped == event.keyCode) MediaKeyForwarder.label(event.keyCode)
            else "${MediaKeyForwarder.label(event.keyCode)}→${MediaKeyForwarder.label(mapped)}（映射）"
            Log.i(
                TAG,
                "收到 $name ${if (down) "按下" else "抬起"}，来自${source.label}：" +
                    "${result.note}${if (result.handled) "" else "（不吃掉）"}",
            )
        }
        deliver(result)
        return result.handled
    }

    private fun deliver(result: MediaKeyForwarder.Result) {
        if (result.keys.isEmpty()) return
        val current = target ?: return
        for (key in result.keys) {
            Log.i(
                TAG,
                "发给手机（${current.label}）：${if (key.action == HiSightInput.Key.Action.DOWN) "按下" else "抬起"} " +
                    MediaKeyForwarder.label(key.keyCode),
            )
            current.send(key)
        }
    }

    /**
     * 媒体按钮会话在「按键就绪」且「替手机拿着媒体焦点」时存在；录入按键期间也强制保持——
     * 录入多在断开连接时做，部分车机只把方向盘键派给媒体会话，没会话就捕获不到。
     */
    private fun updateSession(why: String) {
        val current = target
        val want = capture != null || (current != null && current.keysReady && current.mediaFocus)
        val open = session
        if (want && open == null) {
            val context = appContext ?: return
            session = try {
                MediaKeySession(context, SESSION_TAG, SessionListener)
            } catch (e: RuntimeException) {
                Log.w(TAG, "建媒体按钮会话失败（${e.javaClass.simpleName}：${e.message}），只能在投屏页前台时转键")
                null
            }
            if (session != null) Log.i(TAG, "建媒体按钮会话（$why）：不在前台时按方向盘也转给手机")
        } else if (!want && open != null) {
            open.close()
            session = null
            Log.i(TAG, "关媒体按钮会话（$why）：不在前台时方向盘键交还车机")
        }
    }

    private object SessionListener : MediaKeySession.Listener {
        override fun onMediaKey(event: KeyEvent): Boolean {
            val capturing = capture
            if (capturing != null) {
                // 录入弹框期间不转发，返回键仍交还系统关弹框；其余键交给录入回调。
                if (event.keyCode == KeyEvent.KEYCODE_BACK) return false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    Log.i(TAG, "录入收到键 ${event.keyCode}（${MediaKeyMapping.label(event.keyCode)}），来自媒体会话")
                    capturing(event.keyCode)
                }
                return true
            }
            return handle(event, MediaKeyForwarder.Source.SESSION)
        }

        override fun onCommand(command: MediaKeyForwarder.Command) {
            val capturing = capture
            if (capturing != null) {
                // 录入期间车机可能把方向盘键转成播放控制命令而不是 KeyEvent，同样拿来录入。
                Log.i(TAG, "录入收到命令 ${MediaKeyForwarder.label(command.keyCode)}，来自媒体会话")
                capturing(command.keyCode)
                return
            }
            val result = forwarder.onCommand(command)
            Log.i(TAG, "收到播放控制命令 ${MediaKeyForwarder.label(command.keyCode)}，来自媒体会话：${result.note}")
            deliver(result)
        }
    }

    private fun yesNo(value: Boolean) = if (value) "是" else "否"

    private const val SESSION_TAG = "OpenHC"
}
