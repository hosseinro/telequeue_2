package ir.telequeue.app

import android.content.Context

object QueueStateCoordinator {

    interface Listener {
        fun onStateChanged()
    }

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var currentIndex: Int = 0
        private set

    @Volatile
    var waitingForClear: Boolean = false
        private set

    private val listeners = mutableSetOf<Listener>()

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        listeners.forEach { it.onStateChanged() }
    }

    fun start(context: Context): String? {
        val db = QueueDbHelper(context.applicationContext)
        val active = db.getActiveQueue() ?: return null
        val messages = db.getMessages(active.id)
        if (messages.isEmpty()) {
            stop()
            return null
        }
        isRunning = true
        currentIndex = 0
        waitingForClear = true
        notifyListeners()
        return messages[0].content
    }

    fun consumeNextOnClear(context: Context): String? {
        if (!isRunning || !waitingForClear) return null
        val db = QueueDbHelper(context.applicationContext)
        val active = db.getActiveQueue() ?: run {
            stop()
            return null
        }
        val messages = db.getMessages(active.id)
        val nextIndex = currentIndex + 1
        if (nextIndex >= messages.size) {
            stop()
            return null
        }
        currentIndex = nextIndex
        waitingForClear = true
        notifyListeners()
        return messages[nextIndex].content
    }

    fun stop() {
        isRunning = false
        currentIndex = 0
        waitingForClear = false
        notifyListeners()
    }

    fun refreshUi() {
        notifyListeners()
    }
}
