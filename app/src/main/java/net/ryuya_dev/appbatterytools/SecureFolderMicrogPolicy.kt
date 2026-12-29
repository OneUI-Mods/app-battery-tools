package net.ryuya_dev.appbatterytools

/** フォルダごとに前面の UID と MicroG の稼働状態を分け、一度だけ停止を予約する。 */
internal object SecureFolderMicrogPolicy {
    const val RULE = "systemui-secure-folder-microg-v1"
    const val CONTRACT = "systemui-secure-folder-microg"
    const val OPTION = "secure_folder_microg_only"
    const val UID_RANGE = 100_000
    const val FOREGROUND = 100
    const val GONE = 1000
    val users = 150..160

    fun isSecureFolderUser(userId: Int) = userId in users

    fun userId(uid: Int) = uid / UID_RANGE

    fun enabled(master: Boolean, option: Boolean) = master && option

    /** 稼働監視は端末が受理した最初の境界だけを使う。 */
    fun <T> listenForRunning(register: (Int) -> T): T {
        for (cutpoint in intArrayOf(400, 300)) {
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
