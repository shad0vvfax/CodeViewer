package com.vbviewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Layout
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import com.vbviewer.databinding.ActivityViewerBinding
import java.io.BufferedReader
import java.io.InputStreamReader

class ViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityViewerBinding

    private var parse: VbParser.ParseResult = VbParser.ParseResult(emptyList(), emptyList())
    private var suppressSpinnerEvents = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val title = intent.getStringExtra(EXTRA_TITLE) ?: "VB File"
        supportActionBar?.title = title

        val text = loadPayload() ?: run {
            binding.code.text = getString(R.string.load_failed)
            return
        }

        parse = VbParser.parse(text)
        binding.code.setText(VbHighlighter.highlight(text), android.widget.TextView.BufferType.SPANNABLE)

        setupTypeSpinner()
        setupMemberSpinner(initial = true)

        binding.code.viewTreeObserver.addOnGlobalLayoutListener {
            // Ensure the first-time selection scrolls once the layout is measured.
            if (pendingScrollLine != null) {
                scrollToLine(pendingScrollLine!!)
                pendingScrollLine = null
            }
        }
    }

    // ---- payload loading --------------------------------------------------

    private fun loadPayload(): String? {
        intent.getStringExtra(EXTRA_TEXT)?.let { return it }
        val uri: Uri? = intent.getParcelableExtra(EXTRA_URI) ?: intent.data
        uri ?: return null
        supportActionBar?.title = queryDisplayName(uri) ?: uri.lastPathSegment ?: "VB File"
        return runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }
        }.getOrNull()
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    // ---- dropdowns --------------------------------------------------------

    private val typeItems: List<TypeEntry> by lazy {
        val list = mutableListOf<TypeEntry>()
        if (parse.fileLevel.isNotEmpty() || parse.types.isEmpty()) {
            list += TypeEntry.FileLevel
        }
        for (t in parse.types) list += TypeEntry.Real(t)
        list
    }

    private fun setupTypeSpinner() {
        val labels = typeItems.map { it.label() }
        val adapter = ArrayAdapter(this, R.layout.spinner_item, labels).also {
            it.setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        binding.typeSpinner.adapter = adapter
        binding.typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (suppressSpinnerEvents) return
                val entry = typeItems.getOrNull(position) ?: return
                setupMemberSpinner()
                if (entry is TypeEntry.Real) scrollToLine(entry.type.line)
            }
            override fun onNothingSelected(parent: AdapterView<*>) { }
        }
    }

    private fun setupMemberSpinner(initial: Boolean = false) {
        val entry = typeItems.getOrNull(binding.typeSpinner.selectedItemPosition)
            ?: TypeEntry.FileLevel
        val members = when (entry) {
            TypeEntry.FileLevel -> parse.fileLevel
            is TypeEntry.Real -> entry.type.members
        }

        val labels = mutableListOf<String>()
        labels += if (members.isEmpty()) "(no members)" else "(select member)"
        for (m in members) labels += memberLabel(m)

        val adapter = ArrayAdapter(this, R.layout.spinner_item, labels).also {
            it.setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        suppressSpinnerEvents = true
        binding.memberSpinner.adapter = adapter
        binding.memberSpinner.setSelection(0)
        suppressSpinnerEvents = false

        binding.memberSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (suppressSpinnerEvents) return
                if (position <= 0) return
                val member = members.getOrNull(position - 1) ?: return
                scrollToLine(member.line)
            }
            override fun onNothingSelected(parent: AdapterView<*>) { }
        }
        if (initial) {
            // No auto-scroll on first open.
        }
    }

    private fun memberLabel(m: VbParser.MemberNode): String {
        val icon = when (m.kind) {
            "Sub" -> "◼"
            "Function" -> "ƒ"
            "Property" -> "◈"
            "Event" -> "⚡"
            "Field" -> "▪"
            "Declare" -> "↧"
            "Operator" -> "±"
            "Constructor" -> "★"
            "EnumValue" -> "•"
            else -> "·"
        }
        return "$icon  ${m.kind}  ${m.signature}"
    }

    // ---- scroll & highlight -----------------------------------------------

    private var pendingScrollLine: Int? = null
    private var currentHighlight: BackgroundColorSpan? = null

    private fun scrollToLine(line: Int) {
        val tv = binding.code
        val layout: Layout? = tv.layout
        if (layout == null) {
            pendingScrollLine = line
            return
        }
        val safeLine = line.coerceIn(0, layout.lineCount - 1)
        val y = layout.getLineTop(safeLine)
        val scroller = binding.codeScroll as NestedScrollView
        scroller.post { scroller.smoothScrollTo(0, y) }

        // Flash the target line so the user knows where they landed.
        val start = layout.getLineStart(safeLine)
        val end = layout.getLineEnd(safeLine)
        val spannable = tv.text as? Spannable ?: return
        currentHighlight?.let { spannable.removeSpan(it) }
        val span = BackgroundColorSpan(0x33FFC800.toInt())
        spannable.setSpan(span, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        currentHighlight = span
        tv.postDelayed({
            currentHighlight?.let { spannable.removeSpan(it); if (currentHighlight === it) currentHighlight = null }
        }, 1400)
    }

    // ---- type entries -----------------------------------------------------

    private sealed class TypeEntry {
        object FileLevel : TypeEntry()
        data class Real(val type: VbParser.TypeNode) : TypeEntry()

        fun label(): String = when (this) {
            FileLevel -> "◇  (File level)"
            is Real -> "${kindIcon(type.kind)}  ${type.kind}  ${type.qualifiedName}"
        }

        private fun kindIcon(kind: String): String = when (kind) {
            "Class" -> "◆"
            "Module" -> "▣"
            "Structure" -> "▤"
            "Interface" -> "◇"
            "Enum" -> "▧"
            else -> "◆"
        }
    }

    companion object {
        private const val EXTRA_URI = "extra.uri"
        private const val EXTRA_TEXT = "extra.text"
        private const val EXTRA_TITLE = "extra.title"

        fun startWithUri(ctx: Context, uri: Uri) {
            ctx.startActivity(Intent(ctx, ViewerActivity::class.java).apply {
                putExtra(EXTRA_URI, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }

        fun startWithText(ctx: Context, text: String, title: String) {
            ctx.startActivity(Intent(ctx, ViewerActivity::class.java).apply {
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_TITLE, title)
            })
        }
    }
}
