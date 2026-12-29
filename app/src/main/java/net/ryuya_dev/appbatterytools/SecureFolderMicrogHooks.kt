package net.ryuya_dev.appbatterytools

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.TaskInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import net.ryuya_dev.appbatterytools.SecureFolderMicrogPolicy as Policy

/** SystemUI のメソッドは変更せず、設定、画面、対象ユーザーの UID の変化だけを受け取る。 */
internal class SecureFolderMicrogHooks(
    private val module: BatteryHookSession,
    private val app: Application,
    private val report: (String, Throwable?, Int?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = BackgroundExecutors.serial("BatterySecureFolder")
    private val platform = SecureFolderPlatform(app)
    @Volatile private var retired = false
    private var monitor: Monitor? = null
    private var stoppedCount = 0

    private val observer =
        object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (
                    uri == null ||
                        uri == ModuleProvider.SETTINGS_URI ||
                        uri.lastPathSegment == "enabled" ||
                        uri.lastPathSegment == Policy.OPTION
                )
                    dispatch(::refreshSettings)
            }
        }

    fun install() {
        check(app.packageName == Targets.SYSTEMUI)
        app.contentResolver.registerContentObserver(ModuleProvider.SETTINGS_URI, true, observer)
        module.onRetire {
            retired = true
            main.removeCallbacksAndMessages(null)
            // 登録中でも、直列キューの最後でリスナーをすべて解除する。
            worker.execute { disable() }
            worker.shutdown()
            app.contentResolver.unregisterContentObserver(observer)
        }
        // 初回設定取得から監視開始までに変更された分を含めて読み直す。
        dispatch(::refreshSettings)
    }

    private fun dispatch(action: () -> Unit) {
        if (retired) return
        BackgroundExecutors.execute(worker, { if (!retired) report("error", it, null) }) {
            if (!retired) action()
        }
    }

    private fun settingsEnabled(): Boolean {
        val config = checkNotNull(callModuleProvider(app, "settings", Targets.SYSTEMUI, null))
        return Policy.enabled(config.getBoolean("enabled"), config.getBoolean(Policy.OPTION))
    }

    private fun disable() {
        val old = monitor
        monitor = null
        old?.close()
    }

    private fun refreshSettings() {
        try {
            if (!settingsEnabled()) {
                disable()
                report("disabled", null, null)
                return
            }
            if (monitor == null) {
                val uids =
                    Policy.users
                        .mapNotNull { user ->
                            platform.microgUid(user)?.let { user to it }
                        }
                        .toMap()
                val next = Monitor(uids)
                monitor = next
                next.start()
            }
            reportActive()
        } catch (failure: Throwable) {
            disable()
            throw failure
        }
    }

    private fun reportActive() {
        if (!retired) report("active", null, stoppedCount.takeIf { it > 0 })
    }

    /** 設定を入れ直した後に届いた旧リスナーや旧タイマーの通知は採用しない。 */
    private inner class Monitor(private val uids: Map<Int, Int>) {
        private val state = Policy.State(uids, ::schedule, main::removeCallbacksAndMessages)
        private val listeners = mutableListOf<Any>()
        private var registered = false
        private val screenReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val screenOff = intent.action == Intent.ACTION_SCREEN_OFF
                    dispatch {
                        if (monitor !== this@Monitor) return@dispatch
                        for (user in uids.keys) evaluate(user, screenOff)
                    }
                }
            }

        fun start() {
            state.enabled = true
            listeners += Policy.listenForRunning { platform.listen(it, ::onImportance) }
            // 稼働監視の境界をまたがない「前面からサービスへ」の移動も検出する。
            // 追加の境界を許可しない端末でも、登録済みの稼働監視は維持する。
            runCatching { platform.listen(Policy.FOREGROUND, ::onImportance) }
                .onSuccess { listeners.add(it) }
                .onFailure { Log.w("AppBatteryTools", "前面への遷移を追加監視できませんでした", it) }
            app.registerReceiver(
                screenReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                Context.RECEIVER_EXPORTED,
            )
            registered = true
            for ((user, uid) in uids) {
                state.onImportance(uid, platform.importance(uid))
                evaluate(user)
            }
        }

        fun close() {
            state.enabled = false
            if (registered)
                runCatching { app.unregisterReceiver(screenReceiver) }
                    .onFailure { Log.w("AppBatteryTools", "画面の監視を解除できませんでした", it) }
            for (listener in listeners) {
                runCatching { platform.remove(listener) }
                    .onFailure {
                        Log.w("AppBatteryTools", "UID 監視を解除できませんでした", it)
                    }
            }
            listeners.clear()
        }

        private fun onImportance(uid: Int, importance: Int) {
            val user = Policy.userId(uid)
            val microg = uids[user] ?: return
            dispatch {
                if (monitor !== this) return@dispatch
                // 複数の境界から遅れて届いた通知で停止済みの状態を巻き戻さない。
                state.onImportance(uid, if (uid == microg) platform.importance(uid) else importance)
                evaluate(user)
            }
        }

        private fun evaluate(user: Int, screenOff: Boolean = false) {
            if (!state.isMicrogRunning(user)) return
            val interactive = platform.interactive()
            val visible =
                interactive &&
                    !state.isFolderOpen(user, true, false) &&
                    platform.hasVisibleTaskInUser(user)
            state.evaluate(
                user,
                interactive,
                visible,
                SystemClock.uptimeMillis(),
                screenOff && !interactive,
            )
        }

        private fun schedule(ticket: Policy.Ticket) {
            main.postAtTime(
                {
                    dispatch {
                        if (monitor !== this || !state.isPending(ticket)) return@dispatch
                        try {
                            expire(ticket)
                        } finally {
                            state.discard(ticket)
                        }
                    }
                },
                ticket,
                ticket.deadline,
            )
        }

        private fun expire(ticket: Policy.Ticket) {
            val user = ticket.userId
            val uid = uids.getValue(user)
            // 設定通知の配信遅延や、予約後のアンインストール・再導入にも備える。
            if (!settingsEnabled()) {
                disable()
                report("disabled", null, null)
                return
            }
            if (platform.microgUid(user) != uid) return
            val visible = platform.hasVisibleTaskInUser(user)
            val importance = platform.importance(uid)
            val interactive = platform.interactive()
            if (retired || module.isRetired) return
            state.expire(ticket, importance, interactive, visible) {
                platform.forceStop(it)
                stoppedCount++
                reportActive()
            }
        }
    }
}

/** 未作成のユーザーや MicroG を確認できないユーザーだけを監視対象から外す。 */
internal inline fun resolveMicrogUid(user: Int, lookup: () -> Int): Int? {
    if (!Policy.isSecureFolderUser(user)) return null
    return try {
        lookup().takeIf { Policy.userId(it) == user }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (error: InvocationTargetException) {
        when (error.targetException) {
            is PackageManager.NameNotFoundException,
            is SecurityException,
            is IllegalArgumentException,
            is IllegalStateException -> null
            else -> throw error
        }
    }
}

/** 特権 API の差異をここで吸収し、ユーザーや可視性が不明なら強制停止しない。 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi")
private class SecureFolderPlatform(private val app: Application) {
    private val manager = app.getSystemService(ActivityManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val type = ActivityManager::class.java
    private val listenerType by lazy {
        Class.forName("android.app.ActivityManager\$OnUidImportanceListener")
    }
    private val getImportance by lazy { type.getMethod("getUidImportance", Integer.TYPE) }
    private val getPackageUidAsUser by lazy {
        PackageManager::class
            .java
            .getMethod(
                "getPackageUidAsUser",
                String::class.java,
                PackageManager.PackageInfoFlags::class.java,
                Integer.TYPE,
            )
    }

    fun interactive() = power.isInteractive

    fun microgUid(user: Int): Int? =
        resolveMicrogUid(user) {
            // 未作成のユーザーに対する Context の生成を避け、ユーザー ID を直接指定する。
            getPackageUidAsUser.invoke(
                app.packageManager,
                Targets.MICROG,
                PackageManager.PackageInfoFlags.of(0L),
                user,
            ) as Int
        }

    fun importance(uid: Int) = getImportance.invoke(manager, uid) as Int

    fun listen(cutpoint: Int, changed: (Int, Int) -> Unit): Any {
        val listener =
            Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) {
                proxy,
                method,
                args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    "toString" -> "AppBatteryTools.UidListener"
                    "onUidImportance" -> {
                        changed(args!![0] as Int, args[1] as Int)
                        null
                    }
                    else -> null
                }
            }
        val add = type.getMethod("addOnUidImportanceListener", listenerType, Integer.TYPE)
        add.invoke(manager, listener, cutpoint)
        return listener
    }

    fun remove(listener: Any) {
        type.getMethod("removeOnUidImportanceListener", listenerType).invoke(manager, listener)
    }

    private val taskUser by lazy { TaskInfo::class.java.getField("userId") }
    private val visibleMethod by lazy {
        runCatching { TaskInfo::class.java.getMethod("isVisible") }.getOrNull()
    }
    private val visibleField by lazy { TaskInfo::class.java.getField("isVisible") }

    @Suppress("DEPRECATION")
    fun hasVisibleTaskInUser(user: Int): Boolean {
        val tasks = runCatching {
            val service =
                Class.forName("android.app.ActivityTaskManager")
                    .getMethod("getService")
                    .invoke(null)
            Class.forName("android.app.IActivityTaskManager")
                .getMethod(
                    "getTasks",
                    Integer.TYPE,
                    java.lang.Boolean.TYPE,
                    java.lang.Boolean.TYPE,
                    Integer.TYPE,
                )
                .invoke(service, 32, false, false, -1) as List<*>
        }
            .getOrElse { manager.getRunningTasks(32) }
        return tasks.any { task ->
            taskUser.getInt(task) == user &&
                (visibleMethod?.invoke(task) as? Boolean ?: visibleField.getBoolean(task))
        }
    }

    fun forceStop(user: Int) {
        require(Policy.isSecureFolderUser(user))
        try {
            type
                .getMethod("forceStopPackageAsUser", String::class.java, Integer.TYPE)
                .invoke(manager, Targets.MICROG, user)
        } catch (error: ReflectiveOperationException) {
            // 呼び出し先が例外を返したときは、同じ停止要求を二重送信しない。
            if (error is InvocationTargetException) throw error
            val service = type.getMethod("getService").invoke(null)
            Class.forName("android.app.IActivityManager")
                .getMethod("forceStopPackage", String::class.java, Integer.TYPE)
                .invoke(service, Targets.MICROG, user)
        }
    }
}
