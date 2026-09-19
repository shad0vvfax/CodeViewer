package com.codeviewer

import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * RecyclerView adapter that shows one VB source line per row. Only the
 * currently visible lines are ever measured and drawn, which keeps
 * scrolling smooth on files that would choke a single giant TextView.
 *
 * Beyond just text, the adapter also renders:
 *  - An optional line-number gutter on the left (shown when
 *    [showLineNumbers] is true, sized to fit the widest line-number
 *    string via [gutterWidthPx]).
 *  - Live search-match highlights via [setSearchMatches] - each per-line
 *    range gets a subtle background, the currently focused match gets a
 *    stronger one.
 *  - A per-row flash background for the last dropdown-jump target via
 *    [setFlash].
 */
class CodeLineAdapter(
    private val lines: List<CharSequence>,
    private val flashColor: Int,
    private val searchHighlight: Int,
    private val searchCurrentHighlight: Int,
) : RecyclerView.Adapter<CodeLineAdapter.VH>() {

    private var flashedLine: Int = -1

    /** When true, the gutter TextView is shown. Toggling triggers a rebind. */
    var showLineNumbers: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyItemRangeChanged(0, itemCount)
            }
        }

    /** Pixel width for the gutter TextView (recomputed by the activity). */
    var gutterWidthPx: Int = 0
        set(value) {
            if (field != value) {
                field = value
                notifyItemRangeChanged(0, itemCount)
            }
        }

    private var matchesByLine: Map<Int, List<IntRange>> = emptyMap()
    private var currentMatchLine: Int = -1
    private var currentMatchRange: IntRange? = null

    class VH(
        row: View,
        val lineNumber: TextView,
        val text: TextView,
    ) : RecyclerView.ViewHolder(row)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val row = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_code_line, parent, false)
        val ln = row.findViewById<TextView>(R.id.lineNumber)
        val tv = row.findViewById<TextView>(R.id.lineText)
        return VH(row, ln, tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        // ---- line number gutter ----
        if (showLineNumbers) {
            holder.lineNumber.visibility = View.VISIBLE
            holder.lineNumber.text = (position + 1).toString()
            if (gutterWidthPx > 0 && holder.lineNumber.layoutParams.width != gutterWidthPx) {
                holder.lineNumber.layoutParams = holder.lineNumber.layoutParams.also { it.width = gutterWidthPx }
            }
        } else {
            holder.lineNumber.visibility = View.GONE
        }

        // ---- text + optional search highlight ----
        val base = lines[position]
        val ranges = matchesByLine[position]
        val displayed: CharSequence = if (ranges.isNullOrEmpty()) {
            base
        } else {
            val sb = SpannableStringBuilder(base)
            for (r in ranges) {
                sb.setSpan(
                    BackgroundColorSpan(searchHighlight),
                    r.first, r.last + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            if (position == currentMatchLine) {
                currentMatchRange?.let { cr ->
                    sb.setSpan(
                        BackgroundColorSpan(searchCurrentHighlight),
                        cr.first, cr.last + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            sb
        }
        holder.text.setText(displayed, TextView.BufferType.SPANNABLE)

        // ---- dropdown-jump flash ----
        holder.itemView.setBackgroundColor(
            if (position == flashedLine) flashColor else Color.TRANSPARENT
        )
    }

    override fun getItemCount(): Int = lines.size

    fun setFlash(line: Int) {
        val old = flashedLine
        flashedLine = line
        if (old >= 0 && old < itemCount) notifyItemChanged(old)
        if (line >= 0 && line < itemCount && line != old) notifyItemChanged(line)
    }

    /**
     * Replace the current search-match state. Rebinds every visible row.
     * @param matches per-line list of match ranges (character offsets
     *                within the line's plain text).
     * @param currentLine line index of the "current" match to highlight
     *                    stronger, or -1 to skip.
     * @param currentRange the range within `currentLine` to highlight
     *                     stronger, or null.
     */
    fun setSearchMatches(
        matches: Map<Int, List<IntRange>>,
        currentLine: Int,
        currentRange: IntRange?,
    ) {
        matchesByLine = matches
        currentMatchLine = currentLine
        currentMatchRange = currentRange
        notifyItemRangeChanged(0, itemCount)
    }
}
