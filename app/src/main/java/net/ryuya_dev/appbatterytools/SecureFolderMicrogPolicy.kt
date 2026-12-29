package net.ryuya_dev.appbatterytools

/** SystemUI で受け取るイベントから、対象ごとに独立して停止を予約する。 */
internal object SecureFolderMicrogPolicy {
    const val RULE = "systemui-secure-folder-microg-v1"
    const val CONTRACT = "systemui-secure-folder-microg"
    const val OPTION = "secure_folder_microg_only"
    const val DEVCHECK_PACKAGE = "flar2.devcheck"
    const val DEVCHECK_OPTION = "devcheck_bg_stop"
    private const val CANT_SAVE_STATE = 350
    const val CACHED = 400
    const val DEVCHECK_SCREEN_ON_DELAY_MS = 15_000L
    const val DEVCHECK_SCREEN_OFF_DELAY_MS = 3_000L
    const val UID_RANGE = 100_000
    const val FOREGROUND = 100
    const val GONE = 1000
    val users = 150..160

    fun isSecureFolderUser(userId: Int) = userId in users

    fun userId(uid: Int) = uid / UID_RANGE

    class Settings(master: Boolean, microg: Boolean, devcheck: Boolean) {
        val microgEnabled = master && microg
        val devcheckEnabled = master && devcheck
        val active = microgEnabled || devcheckEnabled
    }

    fun canStop(packageName: String, user: Int) =
        (packageName == Targets.MICROG && isSecureFolderUser(user)) ||
            (packageName == DEVCHECK_PACKAGE && user == 0)

    class Task(val user: Int, val visible: Boolean, val top: String?, val base: String?)

    /** 取得失敗や可視タスクの所属不明を、非表示と誤認しない。 */
    fun hasVisibleTaskForPackage(
        packageName: String,
        user: Int,
        tasks: () -> Sequence<Task>,
    ): Boolean = runCatching {
        tasks().any {
            it.user == user &&
                it.visible &&
                (it.top == packageName ||
                    it.base == packageName ||
                    (it.top == null && it.base == null))
        }
    }
        .getOrDefault(true)

    /** 稼働監視は端末が受理した最初の境界だけを使う。 */
    fun <T> listenForRunning(register: (Int) -> T): T {
        // 境界以下と境界超の間で通知されるため、サービスからキャッシュ待機への遷移には 400 未満の最後の区分を使う。
        for (cutpoint in intArrayOf(CANT_SAVE_STATE, CACHED, 300)) {
            try {
                return register(cutpoint)
            } catch (_: Exception) {
                // 端末によって登録できる境界が異なるため、次の候補を試す。
            }
        }
        return register(125)
    }

    /** 同じ期限でも、再表示を挟んだ古い予約は参照の違いで破棄する。 */
    class Ticket(val userId: Int, val deadline: Long)

    /** UID が未取得、設定が無効、または終了済みなら画面イベントだけでは再予約しない。 */
    class DevCheckState(
        private val schedule: (Ticket) -> Unit,
        private val cancel: (Ticket) -> Unit,
    ) {
        private var pending: Ticket? = null
        private var importance = GONE
        @Volatile
        var uid: Int? = null
            set(value) {
                val next = value?.takeIf { it >= 0 && userId(it) == 0 }
                if (next == field) return
                clearPending()
                importance = GONE
                field = next
            }

        val running
            get() = importance < GONE

        val cached
            get() = importance in CACHED until GONE

        fun onImportance(uid: Int, importance: Int) {
            if (this.uid != uid) return
            this.importance = importance
            if (!cached) clearPending()
        }

        private fun clearPending() {
            pending?.let(cancel)
            pending = null
        }

        fun evaluate(
            interactive: Boolean,
            hasVisibleTask: Boolean,
            now: Long,
            screenOff: Boolean = false,
        ) {
            if (!cached || hasVisibleTask) {
                clearPending()
                return
            }
            val delay =
                if (screenOff && !interactive) DEVCHECK_SCREEN_OFF_DELAY_MS
                else DEVCHECK_SCREEN_ON_DELAY_MS
            val deadline = now + delay
            if (pending?.let { it.deadline <= deadline } == true) return
            clearPending()
            val ticket = Ticket(0, deadline)
            pending = ticket
            schedule(ticket)
        }

        fun isPending(ticket: Ticket) = pending === ticket

        fun discard(ticket: Ticket) {
            if (isPending(ticket)) pending = null
        }

        /** 停止直前にも同じ UID がキャッシュ待機中で、タスクが非表示であることを要求する。 */
        fun expire(
            ticket: Ticket,
            liveUid: Int?,
            liveImportance: (Int) -> Int,
            hasVisibleTask: () -> Boolean,
            stop: () -> Unit,
        ) {
            if (!isPending(ticket)) return
            pending = null
            if (liveUid == null || liveUid != uid) {
                uid = null
                return
            }
            val visible = hasVisibleTask()
            onImportance(liveUid, liveImportance(liveUid))
            if (!cached || visible) return
            stop()
            importance = GONE
        }
    }

    class State(
        microgUids: Map<Int, Int>,
        private val schedule: (Ticket) -> Unit,
        private val cancel: (Ticket) -> Unit,
    ) {
        private class Folder(val microgUid: Int) {
            val foreground = mutableSetOf<Int>()
            var running = false
            var pending: Ticket? = null
        }

        private val folders =
            microgUids
                .filter { (user, uid) ->
                    isSecureFolderUser(user) && userId(uid) == user
                }
                .mapValues { Folder(it.value) }

        var enabled = false
            set(value) {
                field = value
                if (!value)
                    for (folder in folders.values) {
                        clearPending(folder)
                        folder.foreground.clear()
                        folder.running = false
                    }
            }

        fun isMicrogRunning(userId: Int) = folders[userId]?.running == true

        fun foregroundUids(userId: Int) = folders[userId]?.foreground?.toSet().orEmpty()

        fun onImportance(uid: Int, importance: Int) {
            if (!enabled) return
            val folder = folders[userId(uid)] ?: return
            if (importance <= FOREGROUND) folder.foreground.add(uid)
            else folder.foreground.remove(uid)
            if (uid == folder.microgUid) {
                folder.running = importance < GONE
                if (!folder.running) clearPending(folder)
            }
        }

        fun isFolderOpen(userId: Int, interactive: Boolean, hasVisibleTask: Boolean) =
            interactive &&
                userId in folders &&
                (folders.getValue(userId).foreground.isNotEmpty() || hasVisibleTask)

        private fun clearPending(folder: Folder) {
            folder.pending?.let(cancel)
            folder.pending = null
        }

        fun evaluate(
            userId: Int,
            interactive: Boolean,
            hasVisibleTask: Boolean,
            now: Long,
            screenOff: Boolean = false,
        ) {
            val folder = folders[userId] ?: return
            if (!enabled || !folder.running || isFolderOpen(userId, interactive, hasVisibleTask)) {
                clearPending(folder)
                return
            }
            val deadline = now + if (screenOff) 2_500L else 4_000L
            // 同じ状態の通知で期限を延長せず、消灯時はより早い期限だけを採用する。
            if (folder.pending?.let { it.deadline <= deadline } == true) return
            clearPending(folder)
            val ticket = Ticket(userId, deadline)
            folder.pending = ticket
            schedule(ticket)
        }

        fun isPending(ticket: Ticket) = enabled && folders[ticket.userId]?.pending === ticket

        fun discard(ticket: Ticket) {
            if (isPending(ticket)) folders.getValue(ticket.userId).pending = null
        }

        /** 満了時点の情報を使う。停止呼び出しが失敗した場合は停止済みにしない。 */
        fun expire(
            ticket: Ticket,
            liveImportance: Int,
            interactive: Boolean,
            hasVisibleTask: Boolean,
            stop: (Int) -> Unit,
        ) {
            if (!isPending(ticket)) return
            val folder = folders.getValue(ticket.userId)
            folder.pending = null
            onImportance(folder.microgUid, liveImportance)
            if (!folder.running || isFolderOpen(ticket.userId, interactive, hasVisibleTask)) return
            stop(ticket.userId)
            onImportance(folder.microgUid, GONE)
        }
    }
}
