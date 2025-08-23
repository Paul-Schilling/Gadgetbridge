package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.activities.CameraActivity
import nodomain.freeyourgadget.gadgetbridge.activities.welcome.WelcomeActivity
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCameraRemote
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.TestDeviceDialog
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.lang.Boolean
import kotlin.Any
import kotlin.Int
import kotlin.String
import kotlin.let

class MainDebugFragment : AbstractPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)

        findPreference<SwitchPreferenceCompat>("log_to_file")?.let { it ->
            it.setOnPreferenceChangeListener { preference: Preference?, newVal: Any? ->
                val doEnable = Boolean.TRUE == newVal
                try {
                    if (doEnable) {
                        FileUtils.getExternalFilesDir() // ensures that it is created
                    }
                    GBApplication.setupLogging(doEnable)
                } catch (ex: IOException) {
                    GB.toast(
                        requireContext().applicationContext,
                        getString(R.string.error_creating_directory_for_logfiles, ex.localizedMessage),
                        Toast.LENGTH_LONG,
                        GB.ERROR,
                        ex
                    )
                }
                true
            }

            // If we didn't manage to initialize file logging, disable the preference
            if (!GBApplication.getLogging().isFileLoggerInitialized) {
                it.isEnabled = false
                it.setSummary(R.string.pref_write_logfiles_not_available)
            }
        }

        findPreference<Preference>("pref_debug_add_test_device")?.setOnPreferenceClickListener {
            TestDeviceDialog.show(
                requireActivity(),
                null,
                object: TestDeviceDialog.Callback {
                    override fun onDeviceSelected(
                        address: String,
                        deviceType: DeviceType
                    ) {
                        TestDeviceDialog.createTestDevice(
                            requireContext(),
                            deviceType,
                            address,
                            null
                        )
                    }

                }
            )
            true
        }

        findPreference<Preference>("pref_debug_test_new_functionality")?.setOnPreferenceClickListener {
            //GBApplication.deviceService().onTestNewFunction()
            true
        }

        findPreference<Preference>("pref_debug_share_logs")?.setOnPreferenceClickListener {
            showLogSharingWarning()
            true
        }

        findPreference<Preference>("pref_debug_activity_camera")?.setOnPreferenceClickListener {
            val intent = Intent(requireContext().applicationContext, CameraActivity::class.java)
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(
                CameraActivity.intentExtraEvent,
                GBDeviceEventCameraRemote.eventToInt(GBDeviceEventCameraRemote.Event.OPEN_CAMERA)
            )
            requireContext().startActivity(intent)
            true
        }

        findPreference<Preference>("pref_debug_activity_welcome")?.setOnPreferenceClickListener {
            val cameraIntent = Intent(requireContext().applicationContext, WelcomeActivity::class.java)
            requireContext().startActivity(cameraIntent)
            true
        }
    }

    private fun showLogSharingWarning() {
        MaterialAlertDialogBuilder(requireContext())
            .setCancelable(true)
            .setTitle(R.string.warning)
            .setMessage(R.string.share_log_warning)
            .setPositiveButton(R.string.ok) { dialog, which -> shareLog() }
            .setNegativeButton(R.string.Cancel) { dialog, which -> }
            .show()
    }

    private fun shareLog() {
        val fileName = GBApplication.getLogPath()
        if (fileName == null || fileName.isEmpty()) {
            return
        }

        // Flush the logs, so that we ensure latest lines are also there
        GBApplication.getLogging().setImmediateFlush(true)
        LOG.debug("Flushing logs before sharing")
        GBApplication.getLogging().setImmediateFlush(false)

        val logFile = File(fileName)
        if (!logFile.exists()) {
            GB.toast("File does not exist", Toast.LENGTH_LONG, GB.INFO)
            return
        }

        val providerUri = FileProvider.getUriForFile(
            requireContext(),
            requireContext().applicationContext.packageName + ".screenshot_provider",
            logFile
        )

        val emailIntent = Intent(Intent.ACTION_SEND)
        emailIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        emailIntent.setType("*/*")
        emailIntent.putExtra(Intent.EXTRA_SUBJECT, "Gadgetbridge log file")
        emailIntent.putExtra(Intent.EXTRA_STREAM, providerUri)
        startActivity(Intent.createChooser(emailIntent, "Share File"))
    }

    private fun fitnessAppTracking(enabled: Boolean) {
        //OpenTracksController.startRecording(this@DebugActivity)
        //OpenTracksController.stopRecording(this@DebugActivity)
    }

    private fun phoneGpsLocationListener(enabled: Boolean) {
        //GBLocationService.stop(DebugActivity.this, null);
    }

    private fun fitnessAppStatus() {
        val delay = 2 * 1000
        val handler = Handler()
        var runnable: Runnable? = null

        val fitnesStatusBuilder = MaterialAlertDialogBuilder(requireContext())
        fitnesStatusBuilder
            .setCancelable(false)
            .setTitle("openTracksObserver Status")
            .setMessage("Starting openTracksObserver watcher, waiting for an update, refreshing every: " + delay + "ms")
            .setPositiveButton(R.string.ok, object : DialogInterface.OnClickListener {
                override fun onClick(dialog: DialogInterface?, which: Int) {
                    handler.removeCallbacks(runnable!!)
                }
            })
        val alert = fitnesStatusBuilder.show()


        runnable = object : Runnable {
            override fun run() {
                LOG.debug("openTracksObserver debug watch dialog running")
                handler.postDelayed(this, delay.toLong()) //schedule next execution

                val openTracksObserver = GBApplication.app().getOpenTracksObserver()
                if (openTracksObserver == null) {
                    LOG.debug("openTracksObserver is null")
                    alert.cancel()
                    alert.setMessage("openTracksObserver not running")
                    alert.show()
                    return
                }
                LOG.debug("openTracksObserver is not null, updating debug view")
                val timeSecs = openTracksObserver.getTimeMillisChange() / 1000
                val distanceCM = openTracksObserver.getDistanceMeterChange() * 100

                LOG.debug("Time: " + timeSecs + " distanceCM " + distanceCM)
                alert.cancel()
                alert.setMessage("TimeSec: " + timeSecs + " distanceCM " + distanceCM)
                alert.show()
            }
        }
        handler.postDelayed(runnable, delay.toLong())
    }

    private fun testPebbleKitNotification() {
        val pebbleKitIntent = Intent("com.getpebble.action.SEND_NOTIFICATION")
        pebbleKitIntent.putExtra("messageType", "PEBBLE_ALERT")
        pebbleKitIntent.putExtra(
            "notificationData",
            "[{\"title\":\"PebbleKitTest\",\"body\":\"sent from Gadgetbridge\"}]"
        )
        requireContext().getApplicationContext().sendBroadcast(pebbleKitIntent)
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(MainDebugFragment::class.java)
    }
}
