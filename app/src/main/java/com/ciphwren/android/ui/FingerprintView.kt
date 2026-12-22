package com.ciphwren.android.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.ciphwren.android.R
import com.etebase.client.fingerprintWords
import com.etebase.client.prettyFingerprint

/**
 * Inflates the security fingerprint block shown in dialogs: an optional [body], the six fingerprint
 * words of [pubkey] (3 + 3 on two lines, with a copy button), the explanation and the digits.
 */
@SuppressLint("InflateParams") // dialog content: AlertDialog supplies the parent
fun inflateFingerprintView(context: Context, pubkey: ByteArray, body: CharSequence?): View {
    val view = LayoutInflater.from(context).inflate(R.layout.fingerprint_alertdialog, null)

    val bodyView = view.findViewById<TextView>(R.id.body)
    if (body == null)
        bodyView.visibility = View.GONE
    else
        bodyView.text = body

    val words = fingerprintWords(pubkey)
    view.findViewById<TextView>(R.id.fingerprint_words).apply {
        text = words.chunked(3).joinToString("\n") { it.joinToString(" · ") }
        contentDescription = words.joinToString(", ")
    }
    view.findViewById<View>(R.id.copy_words).setOnClickListener {
        val clipboard = ContextCompat.getSystemService(context, ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.fingerprint_words_clip_label), words.joinToString(" ")))
        // Android 13 and later confirm copies themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            Toast.makeText(context, R.string.fingerprint_words_copied, Toast.LENGTH_SHORT).show()
    }

    view.findViewById<TextView>(R.id.fingerprint).text = prettyFingerprint(pubkey)
    return view
}
