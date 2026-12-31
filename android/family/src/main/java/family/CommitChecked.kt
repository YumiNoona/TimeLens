package family

import android.content.SharedPreferences

// Pairing and restore must report disk failures before acknowledging success.
// AndroidX edit(commit = true) discards the Boolean result.
internal inline fun SharedPreferences.commitChecked(block: SharedPreferences.Editor.() -> Unit): Boolean {
    val editor = stagedEditor()
    editor.block()
    return editor.commit()
}

// Some operations stage several conditional changes and explicitly choose when to
// flush them. The KTX edit block cannot return a pending Editor or a success flag.
@Suppress("UseKtx")
internal fun SharedPreferences.stagedEditor(): SharedPreferences.Editor = edit()
