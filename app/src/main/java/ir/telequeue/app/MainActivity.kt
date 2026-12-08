package ir.telequeue.app

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private lateinit var db: QueueDbHelper
    private lateinit var spinnerQueues: Spinner
    private lateinit var etMessageInput: EditText
    private lateinit var emojiGrid: GridLayout
    private lateinit var tvMessagesHeader: TextView
    private lateinit var rvMessages: RecyclerView

    private var queues: List<QueueEntity> = emptyList()
    private var messages: List<MessageEntity> = emptyList()

    private val telegramEmojis = listOf(
        "😀", "😂", "🥰", "😍", "😎", "🤔", "🙏", "👍",
        "👋", "🔥", "✨", "❤️", "💯", "✅", "❌", "📌",
        "📦", "🚚", "💰", "🎉", "🚀", "📢", "💬", "⚡",
        "🔹", "🔸", "⏰", "📝", "🤝", "💎", "⭐", "🎁"
    )

    private val mdPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importMarkdownUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        db = QueueDbHelper(this)

        spinnerQueues = findViewById(R.id.spinnerQueues)
        etMessageInput = findViewById(R.id.etMessageInput)
        emojiGrid = findViewById(R.id.emojiGrid)
        tvMessagesHeader = findViewById(R.id.tvMessagesHeader)
        rvMessages = findViewById(R.id.rvMessages)
        rvMessages.layoutManager = LinearLayoutManager(this)

        setupEmojiKeyboard()
        setupButtons()
        reloadAll()
    }

    private fun setupEmojiKeyboard() {
        telegramEmojis.forEach { emoji ->
            val btn = Button(this).apply {
                text = emoji
                textSize = 18f
                setPadding(4, 4, 4, 4)
                setOnClickListener {
                    val start = etMessageInput.selectionStart.coerceAtLeast(0)
                    etMessageInput.text.insert(start, emoji)
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            }
            emojiGrid.addView(btn, lp)
        }

        findViewById<Button>(R.id.btnToggleEmoji).setOnClickListener {
            emojiGrid.visibility = if (emojiGrid.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    private fun setupButtons() {
        findViewById<Button>(R.id.btnOverlayPermission).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                val svc = Intent(this, FloatingOverlayService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc)
                } else {
                    startService(svc)
                }
                Toast.makeText(this, "دکمه شناور روی صفحه فعال شد", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnAccessibilityPermission).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnImportMessage).setOnClickListener {
            val active = db.getActiveQueue() ?: return@setOnClickListener
            val text = etMessageInput.text.toString()
            if (text.isBlank()) {
                Toast.makeText(this, "متن پیام را وارد کنید", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            db.addMessage(active.id, text)
            etMessageInput.setText("")
            QueueStateCoordinator.refreshUi()
            reloadMessages()
        }

        findViewById<Button>(R.id.btnNewQueue).setOnClickListener {
            showTextDialog("ایجاد صف جدید", "") { name ->
                if (name.isNotBlank()) {
                    db.createQueue(name, setActive = true)
                    reloadAll()
                    QueueStateCoordinator.refreshUi()
                }
            }
        }

        findViewById<Button>(R.id.btnRenameQueue).setOnClickListener {
            val active = db.getActiveQueue() ?: return@setOnClickListener
            showTextDialog("ویرایش نام صف", active.name) { newName ->
                if (newName.isNotBlank()) {
                    db.renameQueue(active.id, newName)
                    reloadAll()
                    QueueStateCoordinator.refreshUi()
                }
            }
        }

        findViewById<Button>(R.id.btnDeleteQueue).setOnClickListener {
            val active = db.getActiveQueue() ?: return@setOnClickListener
            db.deleteQueue(active.id)
            reloadAll()
            QueueStateCoordinator.refreshUi()
        }

        findViewById<Button>(R.id.btnImportMd).setOnClickListener {
            mdPickerLauncher.launch(arrayOf("text/markdown", "text/plain", "*/*"))
        }
    }

    private fun importMarkdownUri(uri: Uri) {
        val rawName = queryDisplayName(uri) ?: "صف_فایل.md"
        val queueName = rawName.replace(Regex("\\.md$", RegexOption.IGNORE_CASE), "").trim()
        val lines = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            reader.readLines().filter { it.isNotBlank() }
        } ?: emptyList()

        if (lines.isEmpty()) {
            Toast.makeText(this, "فایل .md خالی است", Toast.LENGTH_SHORT).show()
            return
        }
        db.importLinesAsQueue(queueName, lines)
        reloadAll()
        QueueStateCoordinator.refreshUi()
        Toast.makeText(this, "${lines.size} پیام در صف «$queueName» ایمپورت شد", Toast.LENGTH_LONG).show()
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) {
                return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun reloadAll() {
        queues = db.getAllQueues()
        val names = queues.map { it.name }
        spinnerQueues.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val activeIdx = queues.indexOfFirst { it.isActive }.coerceAtLeast(0)
        spinnerQueues.setSelection(activeIdx, false)

        spinnerQueues.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = queues.getOrNull(position) ?: return
                if (!chosen.isActive) {
                    db.setActiveQueue(chosen.id)
                    QueueStateCoordinator.stop()
                    reloadMessages()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        reloadMessages()
    }

    private fun reloadMessages() {
        val active = db.getActiveQueue()
        messages = if (active != null) db.getMessages(active.id) else emptyList()
        tvMessagesHeader.text = "پیام‌های صف فعال (${messages.size})"
        rvMessages.adapter = MessageAdapter(
            items = messages,
            onEdit = { msg ->
                showTextDialog("ویرایش پیام", msg.content) { updated ->
                    if (updated.isNotBlank()) {
                        db.updateMessage(msg.id, updated)
                        reloadMessages()
                    }
                }
            },
            onDelete = { msg ->
                db.deleteMessage(msg.id)
                reloadMessages()
            }
        )
    }

    private fun showTextDialog(title: String, initial: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ -> onSave(input.text.toString()) }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private class MessageAdapter(
        private val items: List<MessageEntity>,
        private val onEdit: (MessageEntity) -> Unit,
        private val onDelete: (MessageEntity) -> Unit
    ) : RecyclerView.Adapter<MessageAdapter.VH>() {

        class VH(val view: View) : RecyclerView.ViewHolder(view) {
            val tvText: TextView = view.findViewById(android.R.id.text1)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(android.R.layout.simple_list_item_1, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.tvText.text = "${position + 1}. ${item.content}"
            holder.view.setOnClickListener { onEdit(item) }
            holder.view.setOnLongClickListener {
                onDelete(item)
                true
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
