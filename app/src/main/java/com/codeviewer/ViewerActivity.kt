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
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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

    // Cached measurement + source data, used by line-number and search.
    private var plainLines: List<String> = emptyList()
    private var textSizePx: Float = 0f
    private var horizontalPaddingPx: Int = 0
    private var contentTextWidthPx: Int = 0  // widest source line, no gutter
    private var charWidthPx: Float = 0f      // monospace glyph width

    // ---- feature toggles / search state ---------------------------------

    private var showLineNumbers: Boolean = false

    // Search matches flattened across the whole file.
    private var searchMatches: List<Pair<Int, IntRange>> = emptyList()
    private var currentMatchIdx: Int = -1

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

        setupSearchBar()

        loadAsync()
    }

    // ---- toolbar menu ---------------------------------------------------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.viewer_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_line_numbers)?.isChecked = showLineNumbers
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_search -> {
            openSearchBar()
            true
        }
        R.id.action_line_numbers -> {
            showLineNumbers = !showLineNumbers
            item.isChecked = showLineNumbers
            applyLineNumberSetting()
            true
        }
        android.R.id.home -> {
            onBackPressedDispatcher.onBackPressed()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    // ---- background load pipeline ---------------------------------------

    private fun loadAsync() {
        showLoading(R.string.loading_reading)
        val palette = if (isNightMode()) Palette.DARK else Palette.LIGHT
        textSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics
        )
        horizontalPaddingPx = TypedValue.applyDimension(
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
                val plain = text.split('\n')
                val lines = plain.map { highlighter.highlight(it, palette) }
                val maxWidthPx = measureMaxLineWidth(lines, textSizePx) + horizontalPaddingPx
                LoadOutcome.Success(lang, parsed, plain, lines, maxWidthPx)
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
        plainLines = outcome.plain
        typeItems = buildTypeItems(parse)
        contentTextWidthPx = outcome.maxLineWidthPx
        charWidthPx = measureCharWidth(textSizePx)

        val adapter = CodeLineAdapter(
            outcome.lines,
            flashColor(),
            ContextCompat.getColor(this, R.color.search_match_bg),
            ContextCompat.getColor(this, R.color.search_match_current_bg),
        )
        codeAdapter = adapter
        binding.codeList.adapter = adapter
        applyLineNumberSetting()

        setupTypeSpinner()
        setupMemberSpinner()
        hideLoading()
    }

    private fun onLoadFailed() {
        binding.loadingLabel.setText(R.string.load_failed)
    }

    // ---- measurement -----------------------------------------------------

    private fun measureMaxLineWidth(lines: List<CharSequence>, textSizePx: Float): Int {
        val longest = lines.maxByOrNull { it.length } ?: return 0
        val paint = Paint().apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
        }
        return paint.measureText(longest.toString()).toInt() + 32
    }

    private fun measureCharWidth(textSizePx: Float): Float {
        val paint = Paint().apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
        }
        // "M" is a good proxy for monospace glyph width.
        return paint.measureText("M")
    }

    private fun computeGutterWidthPx(): Int {
        if (plainLines.isEmpty()) return 0
        val digits = plainLines.size.toString().length
        val gutterPaddingPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 16f, resources.displayMetrics
        ).toInt() // 8dp on each side (matches item_code_line.xml paddingHorizontal)
        return (charWidthPx * digits).toInt() + gutterPaddingPx
    }

    private fun applyLineNumberSetting() {
        val adapter = codeAdapter ?: return
        val gutter = if (showLineNumbers) computeGutterWidthPx() else 0
        adapter.gutterWidthPx = gutter
        adapter.showLineNumbers = showLineNumbers
        updateRecyclerListWidth(gutter)
    }

    private fun updateRecyclerListWidth(gutterPx: Int) {
        val neededTextWidth = contentTextWidthPx
        // Defer until HorizontalScrollView has been measured so we know
        // the viewport width; if the content fits in the viewport (even
        // with the gutter) we stretch to MATCH_PARENT so vertical scroll
        // works across the whole visible area.
        binding.codeHScroll.post {
            val vp = binding.codeHScroll.width
            val needed = neededTextWidth + gutterPx
            val target = if (needed <= vp) ViewGroup.LayoutParams.MATCH_PARENT else needed
            binding.codeList.layoutParams = binding.codeList.layoutParams.also {
                it.width = target
            }
        }
    }

    private fun flashColor(): Int = if (isNightMode()) 0x66FFC800.toInt() else 0x44FFC800.toInt()

    // ---- loading overlay ------------------------------------------------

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

    // ---- payload loading ------------------------------------------------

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

    // ---- dropdowns ------------------------------------------------------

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

    // ---- search ---------------------------------------------------------

    private fun setupSearchBar() {
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { }
            override fun afterTextChanged(s: Editable?) {
                updateSearchResults(s?.toString().orEmpty())
            }
        })
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                gotoMatch(+1); true
            } else false
        }
        binding.searchNext.setOnClickListener { gotoMatch(+1) }
        binding.searchPrev.setOnClickListener { gotoMatch(-1) }
        binding.searchClose.setOnClickListener { closeSearchBar() }
    }

    private fun openSearchBar() {
        binding.searchBar.visibility = View.VISIBLE
        binding.searchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSearchBar() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchBar.visibility = View.GONE
        binding.searchInput.setText("")
        clearSearch()
    }

    private fun clearSearch() {
        searchMatches = emptyList()
        currentMatchIdx = -1
        codeAdapter?.setSearchMatches(emptyMap(), -1, null)
        binding.searchMatchCount.text = ""
    }

    private fun updateSearchResults(query: String) {
        val q = query
        if (q.length < 2) {
            clearSearch()
            return
        }
        val all = mutableListOf<Pair<Int, IntRange>>()
        for ((i, line) in plainLines.withIndex()) {
            var start = 0
            while (start <= line.length) {
                val idx = line.indexOf(q, start, ignoreCase = true)
                if (idx < 0) break
                all += i to (idx until idx + q.length)
                start = idx + q.length.coerceAtLeast(1)
            }
        }
        searchMatches = all
        currentMatchIdx = if (all.isNotEmpty()) 0 else -1
        applyMatchesToAdapter()
        if (all.isEmpty()) {
            binding.searchMatchCount.text = getString(R.string.search_no_matches)
        } else {
            binding.searchMatchCount.text =
                getString(R.string.search_match_count, currentMatchIdx + 1, all.size)
            scrollToMatch(all[currentMatchIdx])
        }
    }

    private fun gotoMatch(delta: Int) {
        if (searchMatches.isEmpty()) return
        val n = searchMatches.size
        currentMatchIdx = ((currentMatchIdx + delta) % n + n) % n
        applyMatchesToAdapter()
        binding.searchMatchCount.text =
            getString(R.string.search_match_count, currentMatchIdx + 1, n)
        scrollToMatch(searchMatches[currentMatchIdx])
    }

    private fun applyMatchesToAdapter() {
        val byLine = searchMatches.groupBy({ it.first }, { it.second })
        val cur = searchMatches.getOrNull(currentMatchIdx)
        codeAdapter?.setSearchMatches(byLine, cur?.first ?: -1, cur?.second)
    }

    private fun scrollToMatch(match: Pair<Int, IntRange>) {
        val lm = binding.codeList.layoutManager as LinearLayoutManager
        lm.scrollToPositionWithOffset(match.first, 0)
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
            val plain: List<String>,
            val lines: List<CharSequence>,
            val maxLineWidthPx: Int,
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
