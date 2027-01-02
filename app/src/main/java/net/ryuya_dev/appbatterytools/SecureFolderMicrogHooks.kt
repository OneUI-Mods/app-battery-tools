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
    private val settingsCache = SettingsCache(::settings)
    private var monitor: Monitor? = null
    private var stoppedCount = 0

    /** 読み取りは直列ワーカーに限り、変更通知を受けるメインスレッドでは通信の完了を待たない。 */
    internal class SettingsCache(private val read: () -> Policy.Settings) {
        @Volatile private var currentSettings: Policy.Settings? = null
        private var revision = 0L

        @Synchronized
        fun invalidate() {
            revision++
            currentSettings = null
        }

        fun current(): Policy.Settings? {
            currentSettings?.let {
                return it
            }
            val expected = synchronized(this) { revision }
            val settings = read()
            synchronized(this) {
                // 通信中に届いた変更通知が、次の読み取りを既に予約している。
                if (revision != expected) return null
                currentSettings = settings
                return settings
            }
        }
    }

    private val observer =
        object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (
                    uri == null ||
                        uri == ModuleProvider.SETTINGS_URI ||
                        uri.lastPathSegment == "enabled" ||
                        uri.lastPathSegment == Policy.OPTION ||
                        uri.lastPathSegment == Policy.DEVCHECK_OPTION
                ) {
                    // 更新処理より先にキューへ入った期限通知にも旧設定を使わせない。
                    settingsCache.invalidate()
                    dispatch(::refreshSettings)
                }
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

    private fun settings(): Policy.Settings {
        val config = checkNotNull(callModuleProvider(app, "settings", Targets.SYSTEMUI, null))
        return Policy.Settings(
            master = config.getBoolean("enabled"),
            microg = config.getBoolean(Policy.OPTION),
            devcheck = config.getBoolean(Policy.DEVCHECK_OPTION),
        )
    }

    private fun disable() {
        val old = monitor
        monitor = null
        old?.close()
    }

    private fun refreshSettings() {
        try {
            val settings = settingsCache.current() ?: return
            if (!settings.active) {
                disable()
                report("disabled", null, null)
                return
            }
            val devCheckUid =
                if (settings.devcheckEnabled) platform.packageUid(Policy.DEVCHECK_PACKAGE, 0)
                else null
            // DevCheck だけが有効で未導入なら、設定変更以外の監視は不要。
            if (settings.microgEnabled || devCheckUid != null) {
                val current =
                    monitor
                        ?: Monitor().also {
                            monitor = it
                            it.start()
                        }
                current.configure(settings.microgEnabled, devCheckUid)
            } else disable()
            reportActive()
        } catch (failure: Throwable) {
            settingsCache.invalidate()
            disable()
            throw failure
        }
    }

    private fun reportActive() {
        if (!retired) report("active", null, stoppedCount.takeIf { it > 0 })
    }

    /** 設定を入れ直した後に届いた旧リスナーや旧タイマーの通知は採用しない。 */
    private inner class Monitor {
        @Volatile private var uids = emptyMap<Int, Int>()
        private var state = Policy.State(uids, ::schedule, main::removeCallbacksAndMessages)
        private val devCheck = Policy.DevCheckState(::schedule, main::removeCallbacksAndMessages)
        private var screenOff = !platform.interactive()
        private val listeners = mutableListOf<Any>()
        private var registered = false
        private val screenReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val off = intent.action == Intent.ACTION_SCREEN_OFF
                    dispatch {
                        if (monitor !== this@Monitor) return@dispatch
                        screenOff = off
                        if (devCheck.running) evaluateDevCheck()
                        for (user in uids.keys) evaluate(user, off)
                    }
                }
            }

        fun start() {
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
        }

        /** 切り替えた機能の予約だけを破棄し、もう一方の期限と前面 UID を維持する。 */
        fun configure(microgEnabled: Boolean, devCheckUid: Int?) {
            if (microgEnabled != state.enabled) {
                state.enabled = false
                uids =
                    if (microgEnabled) {
                        Policy.users
                            .mapNotNull { user ->
                                platform.packageUid(Targets.MICROG, user)?.let { user to it }
                            }
                            .toMap()
                    } else emptyMap()
                state = Policy.State(uids, ::schedule, main::removeCallbacksAndMessages)
                state.enabled = microgEnabled
                for ((user, uid) in uids) {
                    state.onImportance(uid, platform.importance(uid))
                    evaluate(user)
                }
            }
            if (devCheck.uid != devCheckUid) {
                devCheck.uid = devCheckUid
                evaluateDevCheck()
            }
        }

        fun close() {
            state.enabled = false
            devCheck.uid = null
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
            if (uid == devCheck.uid) {
                dispatch {
                    if (monitor !== this || uid != devCheck.uid) return@dispatch
                    // 前面復帰を挟んだ場合は、再びキャッシュ待機中でも古い期限を引き継がない。
                    devCheck.onImportance(uid, importance)
                    if (devCheck.running) evaluateDevCheck()
                }
                return
            }
            val user = Policy.userId(uid)
            val microg = uids[user] ?: return
            dispatch {
                if (monitor !== this || uids[user] != microg) return@dispatch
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

        private fun evaluateDevCheck() {
            val uid = devCheck.uid ?: return
            devCheck.onImportance(uid, platform.importance(uid))
            if (!devCheck.cached) return
            devCheck.evaluate(
                interactive = platform.interactive(),
                hasVisibleTask = platform.hasVisibleTaskForPackage(Policy.DEVCHECK_PACKAGE, 0),
                now = SystemClock.uptimeMillis(),
                screenOff = screenOff,
            )
        }

        private fun schedule(ticket: Policy.Ticket) {
            main.postAtTime(
                {
                    dispatch {
                        if (
                            monitor !== this ||
                                (!state.isPending(ticket) && !devCheck.isPending(ticket))
                        )
                            return@dispatch
                        try {
                            expire(ticket)
                        } finally {
                            state.discard(ticket)
                            devCheck.discard(ticket)
                        }
                    }
                },
                ticket,
                ticket.deadline,
            )
        }

        private fun expire(ticket: Policy.Ticket) {
            val user = ticket.userId
            // 設定は変更通知で同期し、再導入の可能性がある UID は停止直前に照合する。
            val settings = settingsCache.current() ?: return
            if (!settings.active) {
                disable()
                report("disabled", null, null)
                return
            }
            if (devCheck.isPending(ticket)) {
                val uid =
                    if (settings.devcheckEnabled) platform.packageUid(Policy.DEVCHECK_PACKAGE, 0)
                    else null
                devCheck.expire(
                    ticket,
                    uid,
                    platform::importance,
                    {
                        platform.hasVisibleTaskForPackage(Policy.DEVCHECK_PACKAGE, 0)
                    },
                ) {
                    stop(Policy.DEVCHECK_PACKAGE, 0)
                }
                return
            }
            if (!settings.microgEnabled) return
            val uid = uids.getValue(user)
            if (platform.packageUid(Targets.MICROG, user) != uid) return
            val visible = platform.hasVisibleTaskInUser(user)
            val importance = platform.importance(uid)
            val interactive = platform.interactive()
            state.expire(ticket, importance, interactive, visible) {
                stop(Targets.MICROG, it)
            }
        }

        private fun stop(packageName: String, user: Int) {
            if (retired) return
            // 可視性の照会中にも設定が変わり得る。変更通知がなければ参照だけで済む。
            val settings = settingsCache.current() ?: return
            if (packageName == Targets.MICROG && !settings.microgEnabled) return
            if (packageName == Policy.DEVCHECK_PACKAGE && !settings.devcheckEnabled) return
            if (retired || module.isRetired) return
            platform.forceStopPackage(packageName, user)
            stoppedCount++
            reportActive()
        }
    }
}

/** 対象外の組み合わせは照会せず、未導入や別ユーザーの UID は採用しない。 */
internal inline fun resolvePackageUid(packageName: String, user: Int, lookup: () -> Int): Int? {
    if (!Policy.canStop(packageName, user)) return null
    return try {
        lookup().takeIf { it >= 0 && Policy.userId(it) == user }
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
    private val addOnUidImportanceListener by lazy {
        type.getMethod("addOnUidImportanceListener", listenerType, Integer.TYPE)
    }
    private val removeOnUidImportanceListener by lazy {
        type.getMethod("removeOnUidImportanceListener", listenerType)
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

    fun packageUid(packageName: String, user: Int): Int? =
        resolvePackageUid(packageName, user) {
            // 未作成のユーザーに対する Context の生成を避け、ユーザー ID を直接指定する。
            getPackageUidAsUser.invoke(
                app.packageManager,
                packageName,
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
        addOnUidImportanceListener.invoke(manager, listener, cutpoint)
        return listener
    }

    fun remove(listener: Any) {
        removeOnUidImportanceListener.invoke(manager, listener)
    }

    private val taskUser by lazy { TaskInfo::class.java.getField("userId") }
    private val visibleMethod by lazy {
        runCatching { TaskInfo::class.java.getMethod("isVisible") }.getOrNull()
    }
    private val visibleField by lazy { TaskInfo::class.java.getField("isVisible") }

    private val activityTaskManagerService by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
    }
    private val getTasksMethod by lazy {
        Class.forName("android.app.IActivityTaskManager")
            .getMethod(
                "getTasks",
                Integer.TYPE,
                java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE,
                Integer.TYPE,
            )
    }

    private fun tasks(): List<*> =
        getTasksMethod.invoke(activityTaskManagerService, 32, false, false, -1) as List<*>

    private fun isVisible(task: Any?) =
        visibleMethod?.invoke(task) as? Boolean ?: visibleField.getBoolean(task)

    @Suppress("DEPRECATION")
    fun hasVisibleTaskInUser(user: Int): Boolean = runCatching {
        tasks()
    }
        .getOrElse { manager.getRunningTasks(32) }
        .any { taskUser.getInt(it) == user && isVisible(it) }

    fun hasVisibleTaskForPackage(packageName: String, user: Int): Boolean =
        Policy.hasVisibleTaskForPackage(packageName, user) {
            tasks().asSequence().map {
                val info = it as TaskInfo
                Policy.Task(
                    taskUser.getInt(info),
                    isVisible(info),
                    info.topActivity?.packageName,
                    info.baseActivity?.packageName,
                )
            }
        }

    private val forceStopPackageAsUserMethod by lazy {
        type.getMethod("forceStopPackageAsUser", String::class.java, Integer.TYPE)
    }
    private val activityManagerService by lazy { type.getMethod("getService").invoke(null) }
    private val iActivityManagerForceStopMethod by lazy {
        Class.forName("android.app.IActivityManager")
            .getMethod("forceStopPackage", String::class.java, Integer.TYPE)
    }

    fun forceStopPackage(packageName: String, user: Int) {
        require(Policy.canStop(packageName, user))
        try {
            forceStopPackageAsUserMethod.invoke(manager, packageName, user)
        } catch (error: ReflectiveOperationException) {
            // 呼び出し先が例外を返したときは、同じ停止要求を二重送信しない。
            if (error is InvocationTargetException) throw error
            iActivityManagerForceStopMethod.invoke(activityManagerService, packageName, user)
        }
    }
}
