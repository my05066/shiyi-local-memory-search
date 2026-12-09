package cn.shiyi.memory

import android.os.Build
import android.view.View
import android.view.WindowInsets

internal fun View.applyScreenInsets() {
    val left = paddingLeft
    val right = paddingRight
    val top = paddingTop
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
        }
        insets
    }
}
