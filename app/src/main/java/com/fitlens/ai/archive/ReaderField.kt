package com.fitlens.ai.archive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
internal fun ReaderField(label: String, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val change by rememberUpdatedState(onChange)
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    DisposableEffect(context) {
        val window = context.activity()?.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = window?.let { it.attributes.flags and flag != 0 } == true
        window?.addFlags(flag)
        onDispose { if (!alreadySecure) window?.clearFlags(flag) }
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = {
            EditText(it).apply {
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
                }
                isSaveEnabled = false
                filters = arrayOf(InputFilter.LengthFilter(4096))
                doAfterTextChanged { text -> change(text?.toString().orEmpty()) }
            }
        },
        onRelease = { it.text.clear() },
        update = {
            it.hint = label
            it.setTextColor(color)
            it.setHintTextColor(color)
            if (it.text.toString() != value) it.setText(value)
        },
    )
}
