package org.nextcloudhub.app

import android.content.Context
import android.util.AttributeSet
import android.webkit.WebView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** Pull-to-refresh only engages when the WebView is already scrolled to the top. */
class SmartSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {
    override fun canChildScrollUp(): Boolean {
        val child = getChildAt(0) as? WebView ?: return false
        return child.scrollY > 0
    }
}
