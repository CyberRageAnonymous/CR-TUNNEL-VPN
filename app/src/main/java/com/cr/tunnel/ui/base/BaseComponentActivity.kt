package com.cr.tunnel.ui.base

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.compose.runtime.Composable
import com.cr.tunnel.R
import com.cr.tunnel.handler.AppLocaleManager
import com.cr.tunnel.ui.compose.AppTheme
import java.io.ByteArrayOutputStream

abstract class BaseComponentActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLocaleManager.onActivityCreated(this)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                ScreenContent()
            }
        }
    }

    @Composable
    protected abstract fun ScreenContent()

    /** Reads a picked file without turning binary data into text. */
    protected fun readFileBytes(uri: Uri, limit: Int = 8 * 1024 * 1024): ByteArray? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) return null
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    } catch (e: Exception) {
        null
    }

    /** Asks for the creator password of a protected `.npvs` file. */
    protected fun askNpvsPassword(onPassword: (String) -> Unit, onCancel: (() -> Unit)? = null) {
        val input = AppCompatEditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val container = FrameLayout(this).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.npvs_password_title)
            .setMessage(R.string.npvs_password_message)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onPassword(input.text?.toString().orEmpty())
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel?.invoke() }
            .setOnCancelListener { onCancel?.invoke() }
            .show()
    }
}
