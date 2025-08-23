package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.app.DatePickerDialog
import android.app.DatePickerDialog.OnDateSetListener
import android.content.Context
import android.os.Bundle
import android.widget.DatePicker
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.Calendar

class ActivityDebugFragment: AbstractPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // TODO activity_list_debug_extra_time_range
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun setFetchTime() {
        val currentDate = Calendar.getInstance()
        val context: Context? = requireContext().getApplicationContext()

        if (context is GBApplication) {
            val gbApp = context
            val devices = gbApp.getDeviceManager().getSelectedDevices()
            if (devices.size == 0) {
                GB.toast("Device not selected/connected", Toast.LENGTH_LONG, GB.INFO)
                return
            }
            DatePickerDialog(requireActivity(), object : OnDateSetListener {
                override fun onDateSet(view: DatePicker?, year: Int, monthOfYear: Int, dayOfMonth: Int) {
                    val date = Calendar.getInstance()
                    date.set(year, monthOfYear, dayOfMonth)

                    val timestamp = date.getTimeInMillis() - 1000
                    GB.toast("Setting lastSyncTimeMillis: " + timestamp, Toast.LENGTH_LONG, GB.INFO)

                    for (device in devices) {
                        val editor = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()).edit()
                        editor.remove("lastSyncTimeMillis") //FIXME: key reconstruction is BAD
                        editor.putLong("lastSyncTimeMillis", timestamp)
                        editor.apply()
                    }
                }
            }, currentDate.get(Calendar.YEAR), currentDate.get(Calendar.MONTH), currentDate.get(Calendar.DATE)).show()
        }

    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(ActivityDebugFragment::class.java)
    }
}
