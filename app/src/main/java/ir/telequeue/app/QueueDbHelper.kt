package ir.telequeue.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class QueueEntity(
    val id: Long,
    val name: String,
    val isActive: Boolean
)

data class MessageEntity(
    val id: Long,
    val queueId: Long,
    val content: String,
    val sortOrder: Int
)

class QueueDbHelper(context: Context) :
    SQLiteOpenHelper(context, "telequeue_local.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE queues (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                queue_id INTEGER NOT NULL,
                content TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                FOREIGN KEY(queue_id) REFERENCES queues(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )

        val cv = ContentValues().apply {
            put("name", "صف پیش‌فرض")
            put("is_active", 1)
            put("created_at", System.currentTimeMillis())
        }
        db.insert("queues", null, cv)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS messages")
        db.execSQL("DROP TABLE IF EXISTS queues")
        onCreate(db)
    }

    fun getAllQueues(): List<QueueEntity> {
        val list = mutableListOf<QueueEntity>()
        readableDatabase.rawQuery(
            "SELECT id, name, is_active FROM queues ORDER BY id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    QueueEntity(
                        id = c.getLong(0),
                        name = c.getString(1),
                        isActive = c.getInt(2) == 1
                    )
                )
            }
        }
        return list
    }

    fun getActiveQueue(): QueueEntity? {
        readableDatabase.rawQuery(
            "SELECT id, name, is_active FROM queues WHERE is_active = 1 LIMIT 1",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                return QueueEntity(c.getLong(0), c.getString(1), true)
            }
        }
        return getAllQueues().firstOrNull()
    }

    fun createQueue(name: String, setActive: Boolean = true): Long {
        val db = writableDatabase
        if (setActive) {
            db.execSQL("UPDATE queues SET is_active = 0")
        }
        val cv = ContentValues().apply {
            put("name", name.trim())
            put("is_active", if (setActive) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        return db.insert("queues", null, cv)
    }

    fun setActiveQueue(queueId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE queues SET is_active = 0")
            db.execSQL("UPDATE queues SET is_active = 1 WHERE id = ?", arrayOf(queueId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun renameQueue(queueId: Long, newName: String) {
        val cv = ContentValues().apply { put("name", newName.trim()) }
        writableDatabase.update("queues", cv, "id = ?", arrayOf(queueId.toString()))
    }

    fun deleteQueue(queueId: Long) {
        writableDatabase.delete("queues", "id = ?", arrayOf(queueId.toString()))
        if (getAllQueues().isEmpty()) {
            createQueue("صف پیش‌فرض", setActive = true)
        } else if (getActiveQueue() == null) {
            setActiveQueue(getAllQueues().first().id)
        }
    }

    fun getMessages(queueId: Long): List<MessageEntity> {
        val list = mutableListOf<MessageEntity>()
        readableDatabase.rawQuery(
            "SELECT id, queue_id, content, sort_order FROM messages WHERE queue_id = ? ORDER BY sort_order ASC, id ASC",
            arrayOf(queueId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    MessageEntity(
                        id = c.getLong(0),
                        queueId = c.getLong(1),
                        content = c.getString(2),
                        sortOrder = c.getInt(3)
                    )
                )
            }
        }
        return list
    }

    fun addMessage(queueId: Long, content: String): Long {
        val nextOrder = getMessages(queueId).size
        val cv = ContentValues().apply {
            put("queue_id", queueId)
            put("content", content)
            put("sort_order", nextOrder)
        }
        return writableDatabase.insert("messages", null, cv)
    }

    fun importLinesAsQueue(queueName: String, lines: List<String>): Long {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val queueId = createQueue(queueName, setActive = true)
            lines.forEachIndexed { index, line ->
                val cv = ContentValues().apply {
                    put("queue_id", queueId)
                    put("content", line)
                    put("sort_order", index)
                }
                db.insert("messages", null, cv)
            }
            db.setTransactionSuccessful()
            queueId
        } finally {
            db.endTransaction()
        }
    }

    fun updateMessage(messageId: Long, newContent: String) {
        val cv = ContentValues().apply { put("content", newContent) }
        writableDatabase.update("messages", cv, "id = ?", arrayOf(messageId.toString()))
    }

    fun deleteMessage(messageId: Long) {
        writableDatabase.delete("messages", "id = ?", arrayOf(messageId.toString()))
    }
}
