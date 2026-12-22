/*
 * Copyright © 2013 – 2016 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui.setup

import android.accounts.Account
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.widget.ProgressBar
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.os.BundleCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ciphwren.android.AccountSettings
import com.ciphwren.android.EtebaseLocalCache
import com.ciphwren.android.HttpClient
import com.ciphwren.android.InvalidAccountException
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.syncadapter.SyncProblemNotification
import com.ciphwren.android.syncadapter.requestSync
import com.ciphwren.android.ui.setup.BaseConfigurationFinder.Configuration
import com.etebase.client.EtebaseException
import com.etebase.client.createClient
import com.etebase.client.Account as EtebaseAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DetectConfigurationFragment : DialogFragment() {
    private val model: DetectionViewModel by viewModels()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val progress = AlertDialog.Builder(requireContext())
            .setTitle(R.string.setting_up_encryption)
            .setMessage(R.string.setting_up_encryption_content)
            .setView(ProgressBar(requireContext()))
            .create()
        progress.setCanceledOnTouchOutside(false)
        isCancelable = false
        return progress
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Logger.log.fine("DetectConfigurationFragment: loading")

        model.findConfiguration(requireContext().applicationContext,
            BundleCompat.getParcelable(requireArguments(), ARG_LOGIN_CREDENTIALS, LoginCredentials::class.java)!!,
            BundleCompat.getParcelable(requireArguments(), ARG_ACCOUNT, Account::class.java))
        model.result.observe(this) { onLoadFinished(it) }
    }


    private fun onLoadFinished(data: Configuration) {
        if (data.isFailed) {
            Logger.log.warning("Failed login configuration ${data.error?.localizedMessage}")
            // no service found: show error message
            parentFragmentManager.beginTransaction()
                    .add(NothingDetectedFragment.newInstance(data.error!!.localizedMessage ?: data.error.toString()), null)
                    .commitAllowingStateLoss()
        } else {
            val account = BundleCompat.getParcelable(requireArguments(), ARG_ACCOUNT, Account::class.java)
            if (account != null)
                logInAgain(account, data)
            else {
                Logger.log.info("Found Etebase account account")
                parentFragmentManager.beginTransaction()
                        .replace(android.R.id.content, CreateAccountFragment.newInstance(data))
                        .addToBackStack(null)
                        .commitAllowingStateLoss()
            }
        }

        dismissAllowingStateLoss()
    }

    /** Stores the session of the new login in the existing [account] and syncs it. */
    private fun logInAgain(account: Account, data: Configuration) {
        val activity = requireActivity()
        val context = activity.applicationContext
        try {
            AccountSettings(context, account).etebaseSession = data.etebaseSession
        } catch (e: InvalidAccountException) {
            Logger.log.warning("Can't store the new session of $account: the account was removed")
            activity.finish()
            return
        }
        Logger.log.info("Logged in to $account again")
        SyncProblemNotification.cancelAll(context, account)
        requestSync(context, account)
        Toast.makeText(context, R.string.login_again_done, Toast.LENGTH_SHORT).show()
        activity.setResult(Activity.RESULT_OK)
        activity.finish()
    }

    class NothingDetectedFragment : DialogFragment() {

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            return AlertDialog.Builder(requireActivity())
                    .setTitle(R.string.setting_up_encryption)
                    .setIcon(R.drawable.ic_error_dark)
                    .setMessage(requireArguments().getString(KEY_LOGS))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        // dismiss
                    }
                    .create()
        }

        companion object {
            private val KEY_LOGS = "logs"

            fun newInstance(logs: String): NothingDetectedFragment {
                val args = Bundle()
                args.putString(KEY_LOGS, logs)
                val fragment = NothingDetectedFragment()
                fragment.arguments = args
                return fragment
            }
        }
    }

    companion object {
        private const val ARG_LOGIN_CREDENTIALS = "credentials"
        private const val ARG_ACCOUNT = "account"

        /** Logs in with [credentials]; to the existing [account] again when it isn't null, else to add an account. */
        fun newInstance(credentials: LoginCredentials, account: Account?): DetectConfigurationFragment {
            val frag = DetectConfigurationFragment()
            val args = Bundle(2)
            args.putParcelable(ARG_LOGIN_CREDENTIALS, credentials)
            args.putParcelable(ARG_ACCOUNT, account)
            frag.arguments = args
            return frag
        }
    }
}

class DetectionViewModel : ViewModel() {
    val result = MutableLiveData<Configuration>()
    private var started = false

    /** Logs in with [credentials]; when logging in to the existing [account] again, only to the same account. */
    fun findConfiguration(context: Context, credentials: LoginCredentials, account: Account?) {
        if (started) return
        started = true
        viewModelScope.launch {
            result.value = withContext(Dispatchers.IO) {
                val config = BaseConfigurationFinder(context, credentials).findInitialConfiguration()
                if (account != null && !config.isFailed)
                    checkSameKeys(context, account, config)
                config
            }
        }
    }

    /**
     * Fails [config] when its login can't read what [account] cached on the phone: the account on the
     * server has other encryption keys (it was recreated under the same name). Its session isn't stored then,
     * so it is logged out on the server.
     */
    private fun checkSameKeys(context: Context, account: Account, config: Configuration) {
        val httpClient = HttpClient.Builder(context).build().okHttpClient
        config.error = try {
            createClient(httpClient, config.url.toString()).use { client ->
                EtebaseAccount.restore(client, config.etebaseSession!!, null)
            }.use { etebase ->
                val refusal = try {
                    val readable = etebase.collectionManager().use { colMgr ->
                        val cache = EtebaseLocalCache.getInstance(context, account.name)
                        synchronized(cache) { cache.readableWith(colMgr) }
                    }
                    if (readable)
                        null
                    else {
                        Logger.log.warning("The new login of $account has other encryption keys than its cache")
                        OtherKeysException(context.getString(R.string.login_again_other_keys, account.name))
                    }
                } catch (e: EtebaseException) {
                    Logger.log.warning("Couldn't read the cache of $account with the new login: $e")
                    e
                }
                if (refusal != null)
                    logOut(etebase)
                refusal
            }
        } catch (e: EtebaseException) {
            Logger.log.warning("Couldn't restore the new login of $account: $e")
            e
        }
    }

    /** Ends the refused session on the server; if that fails, it is left unused. */
    private fun logOut(etebase: EtebaseAccount) {
        try {
            etebase.logout()
        } catch (e: EtebaseException) {
            Logger.log.warning("Couldn't log out the refused session: $e")
        }
    }

    class OtherKeysException(message: String) : Exception(message)
}
