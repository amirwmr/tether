package app.tether.client.ui

import app.tether.client.R

/** A deliberate drag starting at the leading edge. The ordinary Answer button remains accessible. */
internal fun android.app.Activity.answerSwipe(answer: () -> Unit) = android.widget.LinearLayout(this).apply {
    orientation = android.widget.LinearLayout.VERTICAL
    gravity = android.view.Gravity.CENTER
    val scale = resources.displayMetrics.density
    setPadding(0, (16 * scale).toInt(), 0, 0)
    addView(android.widget.TextView(context).apply {
        setText(R.string.swipe_answer)
        setTextColor(context.getColor(R.color.muted))
    })
    addView(android.widget.SeekBar(context).apply {
        contentDescription = context.getString(R.string.swipe_answer)
        val accent = android.content.res.ColorStateList.valueOf(context.getColor(R.color.accent))
        progressTintList = accent
        thumbTintList = accent
        max = 100
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            private var startedNearEdge = false
            private var first = true
            override fun onStartTrackingTouch(bar: android.widget.SeekBar) { first = true; startedNearEdge = false }
            override fun onProgressChanged(bar: android.widget.SeekBar, value: Int, user: Boolean) {
                if (user && first) { startedNearEdge = value < 35; first = false }
            }
            override fun onStopTrackingTouch(bar: android.widget.SeekBar) {
                val complete = startedNearEdge && bar.progress >= 90
                bar.progress = 0
                if (complete) answer()
            }
        })
    }, android.widget.LinearLayout.LayoutParams((240 * scale).toInt(), (48 * scale).toInt()))
}
