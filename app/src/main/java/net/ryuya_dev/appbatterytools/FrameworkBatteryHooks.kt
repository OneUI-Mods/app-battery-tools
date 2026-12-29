package net.ryuya_dev.appbatterytools

import android.app.Activity
import android.app.Application
import android.content.ContextWrapper
import android.os.Bundle
import android.os.PowerManager
import android.view.LayoutInflater
import android.view.View
import android.view.inspector.WindowInspector
import java.util.Collections
import java.util.WeakHashMap

internal class FrameworkBatteryHooks(
    private val module: BatteryHookSession,
    private val app: Application,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    fun install(target: Targets.Target, config: Bundle) {
        val profile = FrameworkBatteryPolicy.resolve(target, config::getBoolean)
        val activities = StartedActivities()
        if (profile.locationGuard || profile.alarms == AlarmThrottlePolicy.Group.BACKGROUND) {
            activities.install(module, app)
        }
        val power = app.getSystemService(PowerManager::class.java)
        fun interactive() = runCatching { power?.isInteractive }.getOrNull() ?: true

        module.beforeRetirement { true }
        if (profile.trimGraphics)
            BackgroundGraphicsTrimHooks(module, app, report, changed).install()
        if (profile.mediaCache)
            MediaSessionCacheHooks(module, app, ::interactive, changed).install()
        if (profile.locationGuard)
            BackgroundLocationGuardHooks(module, activities::count, changed).install()
        profile.alarms?.let {
            AlarmThrottleHooks(module, it, ::interactive, activities::count, changed).install()
        }
        // 取り消しは、ほかのフックをすべて登録できてから一度だけ行う。
        profile.jobs?.let {
            BackgroundJobFilterHooks(module, app, it, ::interactive, activities::count, changed)
                .install()
        }
    }
}

/** メインスレッドの表示状態をジョブや位置要求のスレッドからも参照する。 */
internal class StartedActivities(private val onChanged: (() -> Unit)? = null) :
    Application.ActivityLifecycleCallbacks {
    private val started = Collections.synchronizedMap(WeakHashMap<Activity, Boolean>())

    fun count() = started.size

    fun install(module: BatteryHookSession, app: Application) {
        module.onRetire {
            app.unregisterActivityLifecycleCallbacks(this)
            started.clear()
        }
        app.registerActivityLifecycleCallbacks(this)
        // 再読み込み以前から表示中の画面には onStart が再配信されない。
        val views = runCatching { WindowInspector.getGlobalWindowViews() }.getOrNull().orEmpty()
        for (view in views) {
            if (view.windowVisibility != View.VISIBLE) continue
            // DecorContext の基底は表示用コンテキストのため、画面のインフレーターから所有者を辿る。
            var context =
                runCatching { LayoutInflater.from(view.context).context }.getOrNull()
                    ?: view.context
            while (context is ContextWrapper) {
                if (context is Activity) {
                    if (context.application === app && !context.isDestroyed) start(context)
                    break
                }
                val base = context.baseContext
                if (base === context) break
                context = base
            }
        }
    }

    private fun start(activity: Activity) {
        if (started.put(activity, true) == null && started.size == 1) onChanged?.invoke()
    }

    private fun stop(activity: Activity) {
        if (started.remove(activity) != null && started.isEmpty()) onChanged?.invoke()
    }

    override fun onActivityPreStarted(activity: Activity) = start(activity)

    override fun onActivityStarted(activity: Activity) = start(activity)

    override fun onActivityResumed(activity: Activity) = start(activity)

    override fun onActivityStopped(activity: Activity) = stop(activity)

    override fun onActivityDestroyed(activity: Activity) = stop(activity)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
