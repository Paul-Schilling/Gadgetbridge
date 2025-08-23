package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.content.DialogInterface
import android.os.Bundle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.service.serial.GBDeviceProtocol
import org.slf4j.Logger
import org.slf4j.LoggerFactory

class DeviceDebugFragment: AbstractPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // GBApplication.deviceService().onFetchRecordedData(RecordedDataTypes.TYPE_DEBUGLOGS);
        // GBApplication.deviceService().onReset(GBDeviceProtocol.RESET_FLAGS_REBOOT);
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun factoryReset() {
        MaterialAlertDialogBuilder(requireContext())
            .setCancelable(true)
            .setTitle(R.string.debugactivity_really_factoryreset_title)
            .setMessage(R.string.debugactivity_really_factoryreset)
            .setPositiveButton(R.string.ok, object : DialogInterface.OnClickListener {
                override fun onClick(dialog: DialogInterface?, which: Int) {
                    GBApplication.deviceService().onReset(GBDeviceProtocol.RESET_FLAGS_FACTORY_RESET)
                }
            })
            .setNegativeButton(R.string.Cancel, object : DialogInterface.OnClickListener {
                override fun onClick(dialog: DialogInterface?, which: Int) {
                }
            })
            .show()
    }

    // TODO GBApplication.deviceService().onSetTime();

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(DeviceDebugFragment::class.java)
    }
}
