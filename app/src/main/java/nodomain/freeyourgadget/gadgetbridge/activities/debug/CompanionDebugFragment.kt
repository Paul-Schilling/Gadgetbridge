package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.IntentSender.SendIntentException
import android.os.Build
import android.os.Bundle
import android.widget.Spinner
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.app.ActivityCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.Collections
import java.util.Locale

class CompanionDebugFragment: AbstractPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)
    }
    private val sendTypeSpinner: Spinner? = null

    // TODO
    private fun runSql() {
        GBApplication.deviceService().onTestNewFunction()

        try {
            GBApplication.acquireDB().use { db ->
                db.getDatabase().execSQL("DROP TABLE IF EXISTS TABLE_NAME_TO_DROP_HERE")
            }
        } catch (e: Exception) {
            GB.log("Error accessing database", GB.ERROR, e)
        }
    }

    // TODO pairCurrentAsCompanion

    private fun showCompanion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            LOG.warn("Android version < O, companion devices not supported")
            return
        }

        val manager =
            GBApplication.getContext().getSystemService(Context.COMPANION_DEVICE_SERVICE) as CompanionDeviceManager
        val associations: MutableList<String> = ArrayList<String>(manager.getAssociations())
        Collections.sort<String?>(associations)
        val sb = StringBuilder(String.format(Locale.ROOT, "%d companion devices", associations.size))
        if (!associations.isEmpty()) {
            sb.append("\n")
            for (association in associations) {
                sb.append("\n").append(association)
                val device = GBApplication.app()
                    .getDeviceManager()
                    .getDeviceByAddress(association)
                if (device == null) {
                    sb.append(" (Unknown)")
                } else {
                    sb.append(" (").append(device.getAliasOrName()).append(")")
                }
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setCancelable(false)
            .setTitle("Companion Devices")
            .setMessage(sb.toString())
            .setPositiveButton(R.string.ok, { dialog, which -> })
            .show()
    }

    //@RequiresApi(Build.VERSION_CODES.O)
    // TODO override
    public fun onnActivityResult(requestCode: Int, resultCode: Int, data: Intent) {
        super.onActivityResult(requestCode, resultCode, data)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && requestCode == SELECT_DEVICE_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            val deviceToPair = data.getParcelableExtra<BluetoothDevice?>(CompanionDeviceManager.EXTRA_DEVICE)

            if (deviceToPair != null) {
                if (deviceToPair.getBondState() != BluetoothDevice.BOND_BONDED) {
                    GB.toast("Creating bond...", Toast.LENGTH_SHORT, GB.INFO)
                    deviceToPair.createBond()
                } else {
                    GB.toast("Bonding complete", Toast.LENGTH_LONG, GB.INFO)
                }
            } else {
                GB.toast("No device to pair", Toast.LENGTH_LONG, GB.ERROR)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pairCurrentAsCompanion() {
        val gbApp = requireActivity().getApplicationContext() as GBApplication
        val devices = gbApp.getDeviceManager().getSelectedDevices()
        if (devices.size != 1) {
            GB.toast("Please connect to a single device that you want to pair as companion", Toast.LENGTH_LONG, GB.WARN)
            return
        }

        val device = devices.get(0)

        val manager = requireActivity().getSystemService(Context.COMPANION_DEVICE_SERVICE) as CompanionDeviceManager

        if (manager.getAssociations().contains(device.getAddress())) {
            GB.toast(device.getAliasOrName() + " already paired as companion", Toast.LENGTH_LONG, GB.INFO)
            return
        }

        val deviceFilter = BluetoothDeviceFilter.Builder()
            .setAddress(device.getAddress())
            .build()

        val pairingRequest = AssociationRequest.Builder()
            .addDeviceFilter(deviceFilter)
            .setSingleDevice(true)
            .build()

        val callback: CompanionDeviceManager.Callback = object : CompanionDeviceManager.Callback() {
            override fun onFailure(error: CharSequence?) {
                GB.toast("Companion pairing failed: " + error, Toast.LENGTH_LONG, GB.ERROR)
            }

            override fun onDeviceFound(chooserLauncher: IntentSender) {
                GB.toast("Found device", Toast.LENGTH_SHORT, GB.INFO)

                try {
                    ActivityCompat.startIntentSenderForResult(
                        requireActivity(),
                        chooserLauncher,
                        SELECT_DEVICE_REQUEST_CODE,
                        null,
                        0,
                        0,
                        0,
                        null
                    )
                } catch (e: SendIntentException) {
                    LOG.error("Failed to send intent", e)
                }
            }
        }

        manager.associate(pairingRequest, callback, null)
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(CompanionDebugFragment::class.java)
        const val SELECT_DEVICE_REQUEST_CODE: Int = 1
    }
}
