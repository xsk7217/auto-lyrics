package com.autolyrics

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autolyrics.auto.LyricsBrowserService
import com.autolyrics.lyrics.ChineseConverter
import com.autolyrics.lyrics.providers.LyricsProviders
import com.autolyrics.media.MediaTracker
import com.autolyrics.ui.Palette
import com.autolyrics.ui.ThemeStyler
import com.autolyrics.ui.Themes
import java.util.Collections

/** Phone settings: pick lyrics sources (checkbox) and their order (drag). */
class LyricsSourcesActivity : AppCompatActivity() {

    // 省電模式: the app only tracks songs while Android Auto or one of its screens is on.
    override fun onStart() {
        super.onStart()
        com.autolyrics.media.MediaTracker.getInstance(this).setScreenVisible(true)
    }

    override fun onStop() {
        com.autolyrics.media.MediaTracker.getInstance(this).setScreenVisible(false)
        super.onStop()
    }


    private lateinit var prefs: SharedPreferences
    private val entries = mutableListOf<LyricsProviders.Entry>()
    private lateinit var adapter: SourceAdapter
    private lateinit var touchHelper: ItemTouchHelper
    private lateinit var palette: Palette

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = Themes.current(this)
        ThemeStyler.install(this, R.layout.activity_lyrics_sources)
        prefs = getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }

        entries.addAll(LyricsProviders.load(prefs))
        adapter = SourceAdapter()
        val rv = findViewById<RecyclerView>(R.id.rv_sources)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                Collections.swap(entries, from, to)
                adapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun isLongPressDragEnabled() = true

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                save()
                adapter.notifyItemRangeChanged(0, entries.size) // refresh rank numbers
            }
        })
        touchHelper.attachToRecyclerView(rv)

        findViewById<Button>(R.id.btn_reset_sources).setOnClickListener {
            entries.clear()
            entries.addAll(LyricsProviders.defaults())
            adapter.notifyDataSetChanged()
            save()
        }
        findViewById<Button>(R.id.btn_refetch).setOnClickListener {
            Toast.makeText(this, "換來源中…", Toast.LENGTH_SHORT).show()
            MediaTracker.getInstance(this).refetchFromOtherSource { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btn_clear_cache).setOnClickListener {
            MediaTracker.getInstance(this).clearCache()
            Toast.makeText(this, "已清除歌詞快取", Toast.LENGTH_SHORT).show()
        }

        bindSwitch(R.id.switch_lyrics_title, "aa_lyrics_as_title")
        bindSwitch(R.id.switch_compact_header, "aa_compact_header")
        bindSwitch(R.id.switch_hide_breaks, MediaTracker.PREF_HIDE_BREAKS) {
            MediaTracker.getInstance(this).onDisplaySettingsChanged()
        }
        val tapModes = mapOf(
            R.id.rb_tap_auto to LyricsBrowserService.TAP_MODE_AUTO,
            R.id.rb_tap_folder to LyricsBrowserService.TAP_MODE_FOLDER,
            R.id.rb_tap_original to LyricsBrowserService.TAP_MODE_ORIGINAL
        )
        val tapGroup = findViewById<RadioGroup>(R.id.rg_tap_mode)
        val savedMode = prefs.getString(LyricsBrowserService.PREF_TAP_MODE, LyricsBrowserService.TAP_MODE_AUTO)
        tapGroup.check(tapModes.entries.firstOrNull { it.value == savedMode }?.key ?: R.id.rb_tap_auto)
        tapGroup.setOnCheckedChangeListener { _, checkedId ->
            tapModes[checkedId]?.let { prefs.edit().putString(LyricsBrowserService.PREF_TAP_MODE, it).apply() }
        }

        // Which clients connected and how many custom browse actions they allow
        // (0 = the car does not support the ▶ button, folder mode is used).
        val clients = prefs.getString("aa_client_info", null)
        findViewById<TextView>(R.id.tv_aa_client).text =
            if (clients.isNullOrBlank()) "車機連線資訊：還沒有記錄（連上 Android Auto 後再回來看）"
            else "車機連線資訊（程式 : ▶ 按鈕上限，0 = 不支援）\n$clients"

        bindSwitch(R.id.switch_traditional, MediaTracker.PREF_TRADITIONAL) {
            MediaTracker.getInstance(this).refetchCurrent()
        }
        bindSwitch(R.id.switch_title_guard, MediaTracker.PREF_TITLE_GUARD)
        bindSwitch(R.id.switch_power_save, MediaTracker.PREF_POWER_SAVE) {
            MediaTracker.getInstance(this).onPowerSettingsChanged()
            showPowerStatus()
        }
        showPowerStatus()

        findViewById<TextView>(R.id.tv_traditional_status).text =
            if (ChineseConverter.isAvailable) "此手機支援簡轉繁" else "此手機的系統不支援簡轉繁，開關無效"
    }

    override fun onResume() {
        super.onResume()
        showPowerStatus()
    }

    /** Explains the power-saving switch and shows whether Android Auto is seen as connected. */
    private fun showPowerStatus() {
        val tracker = MediaTracker.getInstance(this)
        val car = if (tracker.isCarConnected) "已連接" else "未連接"
        findViewById<TextView>(R.id.tv_power_status).text =
            "開啟時，沒接 Android Auto 又沒打開 App，就不追播放進度、不抓歌詞也不翻譯；" +
                "Pixel 聽聲辨曲紀錄照常記錄。目前 Android Auto：$car"
    }

    private fun bindSwitch(id: Int, key: String, onChange: (() -> Unit)? = null) {
        val sw = findViewById<SwitchCompat>(id)
        sw.isChecked = prefs.getBoolean(key, true)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(key, checked).apply()
            onChange?.invoke()
        }
    }

    private fun save() = LyricsProviders.save(prefs, entries)

    private inner class SourceHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rank: TextView = view.findViewById(R.id.tv_rank)
        val checkBox: CheckBox = view.findViewById(R.id.cb_enabled)
        val name: TextView = view.findViewById(R.id.tv_name)
        val desc: TextView = view.findViewById(R.id.tv_desc)
        val handle: View = view.findViewById(R.id.drag_handle)
    }

    private inner class SourceAdapter : RecyclerView.Adapter<SourceHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SourceHolder =
            SourceHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.item_lyrics_source, parent, false)
                    .also { ThemeStyler.style(it, palette) }
            )

        override fun getItemCount() = entries.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: SourceHolder, position: Int) {
            val entry = entries[position]
            holder.rank.text = "${position + 1}"
            holder.name.text = entry.provider.displayName
            holder.desc.text = entry.provider.description
            holder.itemView.alpha = if (entry.enabled) 1f else 0.5f

            holder.checkBox.setOnCheckedChangeListener(null)
            holder.checkBox.isChecked = entry.enabled
            holder.checkBox.setOnCheckedChangeListener { _, checked ->
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnCheckedChangeListener
                entries[pos] = entries[pos].copy(enabled = checked)
                holder.itemView.alpha = if (checked) 1f else 0.5f
                save()
            }

            holder.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) touchHelper.startDrag(holder)
                false
            }
        }
    }
}
