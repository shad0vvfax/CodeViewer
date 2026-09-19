package com.codeviewer

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.codeviewer.databinding.ActivityViewerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

class ViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityViewerBinding

    private var parse: ParseResult = ParseResult(emptyList(), emptyList())
    private var typeItems: List<TypeEntry> = emptyList()
    private var suppressSpinnerEvents = false
    private var codeAdapter: CodeLineAdapter? = null
    private var language: Language = Language.VB

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        ViewCompat.setOnApplyWindowInsetsListener(binding.contentRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(
                left = systemBars.left,
                top = systemBars.top,
                right = systemBars.right,
                bottom = systemBars.bottom
            )
            insets
        }

        binding.codeList.layoutManager = LinearLayoutManager(this)
        binding.codeList.setHasFixedSize(true)
        binding.codeList.itemAnimator = null

        val title = intent.getStringExtra(EXTRA_TITLE) ?: "File"
        supportActionBar?.title = title

        loadAsync()
    }

    // ---- background load pipeline ----------------------------------------

    private fun loadAsync() {
        showLoading(R.string.loading_reading)
        val palette = if (isNightMode()) Palette.DARK else Palette.LIGHT
        val textSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics
        )
        val paddingPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 24f, resources.displayMetrics
        ).toInt() // 12dp horizontal padding on each side

        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val loaded = loadPayload() ?: return@withContext LoadOutcome.Failure
                // Normalize Windows / classic-Mac line endings so line
                // indices match between parser and per-line renderer.
                val text = loaded.text.replace("\r\n", "\n").replace('\r', '\n')
                val lang = Language.forFilename(loaded.filename)
                val parser = LanguageSupport.parserFor(lang)
                val highlighter = LanguageSupport.highlighterFor(lang)
                setStage(R.string.loading_parsing)
                val parsed = parser.parse(text)
                setStage(R.string.loading_highlighting)
                val lines = text.split('\n').map { highlighter.highlight(it, palette) }
                val maxWidthPx = measureMaxLineWidth(lines, textSizePx) + paddingPx
                LoadOutcome.Success(lang, parsed, lines, maxWidthPx)
            }
            when (outcome) {
                is LoadOutcome.Success -> onLoaded(outcome)
                LoadOutcome.Failure -> onLoadFailed()
            }
        }
    }

    private fun onLoaded(outcome: LoadOutcome.Success) {
        language = outcome.language
        parse = outcome.parse
        typeItems = buildTypeItems(parse)

        val adapter = CodeLineAdapter(outcome.lines, flashColor())
        codeAdapter = adapter
        binding.codeList.adapter = adapter
        // Defer until HorizontalScrollView has measured, so we can pad the
        // RecyclerView width up to viewport width when the file's lines are
        // all shorter than the screen (otherwise vertical scroll only works
        // inside the narrow RecyclerView bar).
        binding.codeHScroll.post {
            val vp = binding.codeHScroll.width
            val target = if (outcome.maxLineWidthPx <= vp) ViewGroup.LayoutParams.MATCH_PARENT
                         else outcome.maxLineWidthPx
            binding.codeList.layoutParams = binding.codeList.layoutParams.also { it.width = target }
        }

        setupTypeSpinner()
        setupMemberSpinner()
        hideLoading()
    }

    private fun onLoadFailed() {
        binding.loadingLabel.setText(R.string.load_failed)
    }

    // ---- max width measurement -------------------------------------------

    private fun measureMaxLineWidth(lines: List<CharSequence>, textSizePx: Float): Int {
        // Monospace: every glyph is (approximately) the same width, so the
        // longest line by char count wins. One measureText call is enough.
        val longest = lines.maxByOrNull { it.length } ?: return 0
        val paint = Paint().apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
        }
        return paint.measureText(longest.toString()).toInt() + 32
    }

    private fun flashColor(): Int = if (isNightMode()) 0x66FFC800.toInt() else 0x44FFC800.toInt()

    // ---- loading overlay -------------------------------------------------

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

    // ---- payload loading -------------------------------------------------

    private data class LoadedPayload(val text: String, val filename: String?)

    private fun loadPayload(): LoadedPayload? {
        intent.getStringExtra(EXTRA_TEXT)?.let {
            return LoadedPayload(it, intent.getStringExtra(EXTRA_TITLE))
        }
        val uri: Uri? = extractUri(intent) ?: intent.data
        uri ?: return null
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment ?: "File"
        runOnUiThread { supportActionBar?.title = displayName }
        val text = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }
        }.getOrNull() ?: return null
        return LoadedPayload(text, displayName)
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

    private fun isNightMode(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    // ---- dropdowns -------------------------------------------------------

    private fun buildTypeItems(p: ParseResult): List<TypeEntry> {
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

    private fun memberLabel(m: MemberNode): String {
        val icon = when (m.kind) {
            "Sub", "Method" -> "◼"
            "Function" -> "ƒ"
            "Property" -> "◈"
            "Event" -> "⚡"
            "Field" -> "▪"
            "Declare" -> "↧"
            "Operator" -> "±"
            "Constructor" -> "★"
            "Destructor" -> "☓"
            "Indexer" -> "▦"
            "EnumValue" -> "•"
            "Procedure" -> "▶"
            "Label" -> "▷"
            "Macro" -> "◊"
            "Struct" -> "▤"
            "Data" -> "▪"
            "Equ" -> "≡"
            else -> "·"
        }
        return "$icon  ${m.kind}  ${m.signature}"
    }

    // ---- scroll & flash --------------------------------------------------

    private val flashClear = Runnable { codeAdapter?.setFlash(-1) }

    private fun scrollToLine(line: Int) {
        val adapter = codeAdapter ?: return
        val safe = line.coerceIn(0, (adapter.itemCount - 1).coerceAtLeast(0))
        val lm = binding.codeList.layoutManager as LinearLayoutManager
        lm.scrollToPositionWithOffset(safe, 0)
        binding.codeHScroll.scrollTo(0, 0)
        adapter.setFlash(safe)
        binding.codeList.removeCallbacks(flashClear)
        binding.codeList.postDelayed(flashClear, 1400)
    }

    // ---- types -----------------------------------------------------------

    private sealed class TypeEntry {
        object FileLevel : TypeEntry()
        data class Real(val type: TypeNode) : TypeEntry()

        fun label(): String = when (this) {
            FileLevel -> "◇  (File level)"
            is Real -> "${kindIcon(type.kind)}  ${type.kind}  ${type.qualifiedName}"
        }

        private fun kindIcon(kind: String): String = when (kind) {
            "Class" -> "◆"
            "Module" -> "▣"
            "Structure", "Struct" -> "▤"
            "Interface" -> "◇"
            "Enum" -> "▧"
            "Record", "RecordStruct" -> "◈"
            "Section" -> "§"
            "Segment" -> "▥"
            else -> "◆"
        }
    }

    private sealed class LoadOutcome {
        data class Success(
            val language: Language,
            val parse: ParseResult,
            val lines: List<CharSequence>,
            val maxLineWidthPx: Int
        ) : LoadOutcome()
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
