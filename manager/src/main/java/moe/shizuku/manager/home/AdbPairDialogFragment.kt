package moe.shizuku.manager.home

import android.annotation.SuppressLint
import android.app.Application
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.os.Build.VERSION_CODES
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.*
import moe.shizuku.manager.databinding.AdbPairDialogBinding
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import java.net.ConnectException

@RequiresApi(VERSION_CODES.R)
class AdbPairDialogFragment : DialogFragment() {

    private lateinit var binding: AdbPairDialogBinding

    /** Run when the dialog closes, including a successful pairing. */
    var dismissAction: (() -> Unit)? = null

    private val viewModel: ViewModel by activityViewModels()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        binding = AdbPairDialogBinding.inflate(LayoutInflater.from(context))

        val builder = MaterialAlertDialogBuilder(context).apply {
            setTitle(R.string.dialog_adb_pairing_title)
            setView(binding.root)
            setNegativeButton(android.R.string.cancel, null)
            setPositiveButton(android.R.string.ok, null)
        }
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener { onDialogShow(dialog) }
        return dialog
    }

    private fun onDialogShow(dialog: AlertDialog) {
        binding.pairingCode.editText!!.doAfterTextChanged {
            binding.pairingCode.error = null
        }

        binding.pairingCode.error = null

        binding.developerOptions.setOnClickListener {
            SettingsHelper.launchOrHighlightWirelessDebugging(it.context)
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val context = it.context
            val port = try {
                binding.port.editText!!.text.toString().toInt()
            } catch (e: Exception) {
                -1
            }
            if (port > 65535 || port < 1) {
                binding.port.error = context.getString(R.string.dialog_adb_invalid_port)
                return@setOnClickListener
            }

            val password = binding.pairingCode.editText!!.text.toString()

            viewModel.run(port, password)
        }

        // Discovery normally fills this in. When it finds nothing, the port shown in the
        // system pairing dialog can be typed instead, so the field stays usable either way.
        viewModel.port.observe(this) { port ->
            val field = binding.port.editText!!
            if (port > 0 && field.text.isNullOrEmpty()) {
                field.setText(port.toString())
            }
            updateDiscoveryStatus()
        }

        viewModel.discoveryTimedOut.observe(this) { updateDiscoveryStatus() }

        binding.discoveryRetry.setOnClickListener { viewModel.retryDiscovery() }
    }

    /**
     * The not-found note and its Search again button, shown only while discovery has timed
     * out and the port is still empty: a port typed by hand, or one discovery found late,
     * is the answer the note was asking for, so it goes away either way.
     */
    private fun updateDiscoveryStatus() {
        val show = viewModel.discoveryTimedOut.value == true &&
            binding.port.editText?.text.isNullOrEmpty()
        binding.discoveryNotFound.visibility = if (show) View.VISIBLE else View.GONE
        binding.discoveryRetry.visibility = if (show) View.VISIBLE else View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // In onCreate, not onViewCreated: this fragment shows a dialog and returns no
        // view, so onViewCreated is never called for it and the result would go
        // unobserved. LiveData only delivers once the fragment is started, by which
        // point onCreateDialog has built the binding the observer touches.
        val context = requireContext()

        viewModel.result.observe(this) {
            if (it == null) {
                dismissAllowingStateLoss()
            } else {
                when (it) {
                    is ConnectException -> {
                        binding.port.error = context.getString(R.string.cannot_connect_port)
                    }
                    is AdbInvalidPairingCodeException -> {
                        binding.pairingCode.error = context.getString(R.string.paring_code_is_wrong)
                    }
                    is AdbKeyException -> {
                        Toast.makeText(context, context.getString(R.string.adb_error_key_store), Toast.LENGTH_LONG)
                            .apply { setGravity(Gravity.CENTER, 0, 0) }.show()
                    }
                }
            }
        }
    }

    fun show(fragmentManager: FragmentManager) {
        if (fragmentManager.isStateSaved) return
        show(fragmentManager, javaClass.simpleName)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        dismissAction?.invoke()
    }

    override fun getDialog(): AlertDialog? {
        return super.getDialog() as AlertDialog?
    }
}

@SuppressLint("NewApi")
class ViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = getApplication<Application>().applicationContext

    private val _result = MutableLiveData<Throwable?>()
    val result = _result as LiveData<Throwable?>

    private val _port = MutableLiveData<Int>()
    val port = _port as LiveData<Int>

    /**
     * True when discovery has found no pairing service for [DISCOVERY_TIMEOUT_MS]. It is a
     * note, not a stop: discovery keeps running, and a service that appears afterwards
     * still fills the port in and clears this.
     */
    private val _discoveryTimedOut = MutableLiveData(false)
    val discoveryTimedOut = _discoveryTimedOut as LiveData<Boolean>

    private var discoveryTimeout: Job? = null

    @Volatile
    private var resolvedHost: String = "127.0.0.1"

    private val adbMdns: AdbMdns = AdbMdns(appContext, AdbMdns.TLS_PAIRING) {
        if (it.second > 0) {
            resolvedHost = it.first
            discoveryTimeout?.cancel()
            _discoveryTimedOut.postValue(false)
        }
        _port.postValue(it.second)
    }

    init {
        adbMdns.start()
        armDiscoveryTimeout()
    }

    private fun armDiscoveryTimeout() {
        discoveryTimeout?.cancel()
        discoveryTimeout = viewModelScope.launch {
            delay(DISCOVERY_TIMEOUT_MS)
            if ((_port.value ?: -1) <= 0) _discoveryTimedOut.postValue(true)
        }
    }

    /**
     * Searches again from scratch. A discovery that failed to start, or one the platform
     * has quietly wedged, answers nothing however long it is left; stopping and starting
     * is the only way to ask again, and the manual port above stays available throughout.
     */
    fun retryDiscovery() {
        _discoveryTimedOut.value = false
        adbMdns.stop()
        adbMdns.start()
        armDiscoveryTimeout()
    }

    fun run(port: Int, password: String) {
        // Tied to the view model: a dialog that closes takes its pairing attempt with it, so a
        // late success cannot start the server after the user gave up.
        viewModelScope.launch(Dispatchers.IO) {
            val host = resolvedHost

            val key = try {
                AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), "Shizaki-Dev")
            } catch (e: Throwable) {
                e.printStackTrace()
                _result.postValue(AdbKeyException(e))
                return@launch
            }

            runCatching {
                AdbPairingClient(host, port, password, key).use { it.start() }
            }.onFailure {
                _result.postValue(it)
                it.printStackTrace()
            }.onSuccess {
                if (!it) return@onSuccess

                // The device accepted this app's key, so a pairing there is no longer offered.
                ShizukuSettings.setAdbPaired(true)
                // And the pairing was the last thing between the user and a start, so start
                // instead of sending them back to tap Start again.
                ShizukuReceiverStarter.start(
                    appContext,
                    reason = "pairing-dialog",
                    replaceInFlight = true
                )
                _result.postValue(null)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        discoveryTimeout?.cancel()
        adbMdns.stop()
    }

    private companion object {
        /** Long enough for a service that is merely slow, short enough to not look hung. */
        const val DISCOVERY_TIMEOUT_MS = 15_000L
    }
}
