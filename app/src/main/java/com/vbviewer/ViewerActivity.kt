package com.vbviewer

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Layout
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.vbviewer.databinding.ActivityViewerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

class ViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityViewerBinding

    private var parse: VbParser.ParseResult = VbParser.ParseResult(emptyList(), emptyList())
    private var typeItems: List<TypeEntry> = emptyList()
    private var suppressSpinnerEvents = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val title = intent.getStringExtra(EXTRA_TITLE) ?: "VB File"
        supportActionBar?.title = title

        loadAsync()
    }

    private fun loadAsync() {
        showLoading(R.string.loading_reading)
        val palette = if (isNightMode()) VbHighlighter.Palette.DARK else VbHighlighter.Palette.LIGHT
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val text = loadPayload() ?: return@withContext LoadOutcome.Failure
                setStage(R.string.loading_parsing)
                val parsed = VbParser.parse(text)
                setStage(R.string.loading_highlighting)
                val highlighted = VbHighlighter.highlight(text, palette)
                LoadOutcome.Success(parsed, highlighted)
            }
            when (outcome) {
                is LoadOutcome.Success -> onLoaded(outcome)
                LoadOutcome.Failure -> onLoadFailed()
            }
        }
    }

    private fun isNightMode(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun onLoaded(outcome: LoadOutcome.Success) {
        parse = outcome.parse
        typeItems = buildTypeItems(parse)
        binding.code.setText(outcome.highlighted, android.widget.TextView.BufferType.SPANNABLE)
        setupTypeSpinner()
        setupMemberSpinner()
        hideLoading()
    }

    private fun onLoadFailed() {
        binding.code.text = getString(R.string.load_failed)
        hideLoading()
    }

    // ---- loading overlay --------------------------------------------------

    private fun showLoading(stageRes: Int) {
        binding.loadingOverlay.visibility = View.VISIBLE
        binding.loadingLabel.setText(stageRes)
    }

    private suspend fun setStage(stageRes: Int) {
        withContext(Dispatchers.Main) { binding.loadingLabel.setText(stageRes) }
    }

    private fun hideLoading() {
        binding.loadingOverlay.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction {
                binding.loadingOverlay.visibility = View.GONE
                binding.loadingOverlay.alpha = 1f
            }
            .start()
    }

    // ---- payload loading --------------------------------------------------

    private fun loadPayload(): String? {
        intent.getStringExtra(EXTRA_TEXT)?.let { return it }
        val uri: Uri? = extractUri(intent) ?: intent.data
        uri ?: return null
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment ?: "VB File"
        runOnUiThread { supportActionBar?.title = displayName }
        return runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_URI, Uri::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_URI)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    // ---- dropdowns --------------------------------------------------------

    private fun buildTypeItems(p: VbParser.ParseResult): List<TypeEntry> {
        val list = mutableListOf<TypeEntry>()
        if (p.fileLevel.isNotEmpty() || p.types.isEmpty()) list += TypeEntry.FileLevel
        for (t in p.types) list += TypeEntry.Real(t)
        return list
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

    private fun setupMemberSpinner() {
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

    private var currentHighlight: BackgroundColorSpan? = null

    private fun scrollToLine(line: Int) {
        val tv = binding.code
        // If layout isn't measured yet, wait for the next layout pass.
        val layout: Layout? = tv.layout
        if (layout == null) {
            tv.post { scrollToLine(line) }
            return
        }
        val safeLine = line.coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
        val y = layout.getLineTop(safeLine)

        // Steal focus back so no descendant TextView selection cursor makes
        // the NestedScrollView bounce back to the previous position, and
        // snap-scroll (no animation) so nothing races with focus events.
        binding.codeScroll.requestFocus()
        binding.codeScroll.scrollTo(0, y)
        binding.codeHScroll.scrollTo(0, 0)

        val start = layout.getLineStart(safeLine)
        val end = layout.getLineEnd(safeLine)
        val spannable = tv.text as? Spannable ?: return
        currentHighlight?.let { spannable.removeSpan(it) }
        val flashColor = if (isNightMode()) 0x66FFC800.toInt() else 0x44FFC800.toInt()
        val span = BackgroundColorSpan(flashColor)
        spannable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        currentHighlight = span
        tv.postDelayed({
            currentHighlight?.let {
                spannable.removeSpan(it)
                if (currentHighlight === it) currentHighlight = null
            }
        }, 1400)
    }

    // ---- types ------------------------------------------------------------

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

    private sealed class LoadOutcome {
        data class Success(val parse: VbParser.ParseResult, val highlighted: CharSequence) : LoadOutcome()
        data object Failure : LoadOutcome()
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
