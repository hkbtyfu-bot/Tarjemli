package com.tarjemli.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class HistoryActivity : AppCompatActivity() {

    private var items: List<HistoryItem> = emptyList()
    private lateinit var list: ListView
    private lateinit var empty: TextView

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(this@HistoryActivity).inflate(R.layout.item_history, parent, false)
            val it = items[position]
            v.findViewById<TextView>(R.id.tvDst).text = it.dst
            v.findViewById<TextView>(R.id.tvSrc).text = it.src.replace('\n', ' ')
            v.findViewById<TextView>(R.id.tvMeta).text =
                "${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.ts))} • ${it.provider}"
            return v
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        list = findViewById(R.id.listHistory)
        empty = findViewById(R.id.tvEmpty)
        list.adapter = adapter

        list.setOnItemClickListener { _, _, position, _ ->
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("tarjemli", items[position].dst))
            Toast.makeText(this, "تم نسخ الترجمة", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnClearHistory).setOnClickListener {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { Db.get(this@HistoryActivity).clearHistory() }
                load()
            }
        }
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            items = withContext(Dispatchers.IO) { Db.get(this@HistoryActivity).history() }
            adapter.notifyDataSetChanged()
            empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }
    }
}
