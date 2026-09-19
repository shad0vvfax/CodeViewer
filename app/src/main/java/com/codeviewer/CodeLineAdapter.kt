package com.codeviewer

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * RecyclerView adapter that shows one VB source line per row. Only the
 * currently visible lines are ever measured and drawn, which keeps
 * scrolling smooth on files that would choke a single giant TextView.
 *
 * Each row's text is a pre-built Spannable produced by VbHighlighter so
 * highlighting runs once (on the background load) and is not re-done as
 * rows scroll on and off screen.
 */
class CodeLineAdapter(
    private val lines: List<CharSequence>,
    private val flashColor: Int
) : RecyclerView.Adapter<CodeLineAdapter.VH>() {

    private var flashedLine: Int = -1

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val tv = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_code_line, parent, false) as TextView
        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.text.setText(lines[position], TextView.BufferType.SPANNABLE)
        holder.text.setBackgroundColor(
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
}
