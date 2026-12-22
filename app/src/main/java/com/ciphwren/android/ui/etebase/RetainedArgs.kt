package com.ciphwren.android.ui.etebase

import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/**
 * Keeps what a fragment was created with across configuration changes such as rotation:
 * decrypted content and Etebase objects, which can't go into a Bundle.
 */
class RetainedArgs : ViewModel() {
    var value: Any? = null
}

/**
 * Call in `onCreate`. Keeps [args] (the values `newInstance` gave this fragment instance) and
 * returns them; on a fragment recreated after a configuration change, [args] is `null` and the
 * kept values are returned. Returns `null` when nothing was kept (the process was killed).
 */
internal inline fun <reified T : Any> Fragment.retainArgs(args: T?): T? {
    val retained = ViewModelProvider(this)[RetainedArgs::class.java]
    if (args != null)
        retained.value = args
    return retained.value as? T
}
