package com.ztools.app.core.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** Compose 里的 LocalContext 往往是被包了几层的 ContextWrapper,这里一层层剥出真正的 Activity。 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
