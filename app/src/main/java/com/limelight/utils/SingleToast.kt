package com.limelight.utils

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes

/**
 * A single reusable Toast slot. Showing a new message cancels the previous one instead of
 * letting the system Toast queue build up when a menu row is tapped repeatedly.
 */
object SingleToast {
    private var current: Toast? = null

    fun show(context: Context, text: CharSequence, duration: Int = Toast.LENGTH_SHORT) {
        current?.cancel()
        current = Toast.makeText(context.applicationContext, text, duration).also { it.show() }
    }

    fun show(context: Context, @StringRes resId: Int, duration: Int = Toast.LENGTH_SHORT) {
        show(context, context.getString(resId), duration)
    }

    fun cancel() {
        current?.cancel()
        current = null
    }
}
