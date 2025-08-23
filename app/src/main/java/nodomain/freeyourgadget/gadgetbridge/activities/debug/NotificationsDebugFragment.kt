package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.Preference
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.PendingIntentUtils
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.Serializable
import java.util.Objects

class NotificationsDebugFragment: AbstractPreferenceFragment() {

    private val mReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            when (Objects.requireNonNull<String?>(intent.action)) {
                ACTION_REPLY -> {
                    val remoteInput = RemoteInput.getResultsFromIntent(intent)
                    val reply = remoteInput!!.getCharSequence(EXTRA_REPLY)
                    LOG.info("got wearable reply: $reply")
                    GB.toast(context, "got wearable reply: $reply", Toast.LENGTH_SHORT, GB.INFO)
                }

                DeviceService.ACTION_REALTIME_SAMPLES -> handleRealtimeSample(intent.getSerializableExtra(DeviceService.EXTRA_REALTIME_SAMPLE))
                else -> LOG.warn("ignoring intent action {}", intent.action)
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_notifications, rootKey)

        //val spinnerArray = java.util.ArrayList<String?>()
        //for (notificationType in NotificationType.sortedValues()) {
        //    spinnerArray.add(notificationType.name)
        //}
        //val spinnerArrayAdapter: ArrayAdapter<String?> =
        //    ArrayAdapter<String?>(this, android.R.layout.simple_spinner_dropdown_item, spinnerArray)
        //sendTypeSpinner = findViewById<Spinner?>(R.id.sendTypeSpinner)
        //sendTypeSpinner.setAdapter(spinnerArrayAdapter)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val filter = IntentFilter()
        filter.addAction(ACTION_REPLY)
        filter.addAction(DeviceService.ACTION_REALTIME_SAMPLES)
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(mReceiver, filter)
        ContextCompat.registerReceiver(requireContext(), mReceiver, filter, ContextCompat.RECEIVER_EXPORTED) // for ACTION_REPLY
    }

    override fun onDestroy() {
        super.onDestroy()

        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(mReceiver)
        requireContext().unregisterReceiver(mReceiver)
    }

    private fun handleRealtimeSample(extra: Serializable?) {
        if (extra is ActivitySample) {
            val sample = extra as ActivitySample
            GB.toast(requireContext(), "Heart Rate measured: " + sample.getHeartRate(), Toast.LENGTH_LONG, GB.INFO)
        }
    }

    private fun sendNotification() {
        val notificationSpec = NotificationSpec()
        val testString = "editContent.getText().toString()"
        notificationSpec.phoneNumber = testString
        notificationSpec.body = testString
        notificationSpec.sender = testString
        notificationSpec.subject = testString
        if (notificationSpec.type != NotificationType.GENERIC_SMS) {
            // SMS notifications don't have a source app ID when sent by the SMSReceiver,
            // so let's not set it here as well for consistency
            notificationSpec.sourceAppId = BuildConfig.APPLICATION_ID
        }
        notificationSpec.sourceName = requireContext().getApplicationContext().getApplicationInfo()
            .loadLabel(requireContext().getApplicationContext().getPackageManager())
            .toString()
        // FIXME notificationSpec.type = NotificationType.sortedValues()[sendTypeSpinner.getSelectedItemPosition()]
        notificationSpec.attachedActions = ArrayList<NotificationSpec.Action?>()


        // DISMISS action
        val dismissAction = NotificationSpec.Action()
        dismissAction.title = getString(R.string.dismiss)
        dismissAction.type = NotificationSpec.Action.TYPE_SYNTECTIC_DISMISS
        notificationSpec.attachedActions.add(dismissAction)

        if (notificationSpec.type == NotificationType.GENERIC_SMS) {
            // REPLY action
            val replyAction = NotificationSpec.Action()
            replyAction.title = getString(R.string._pebble_watch_reply)
            replyAction.type = NotificationSpec.Action.TYPE_SYNTECTIC_REPLY_PHONENR
            notificationSpec.attachedActions.add(replyAction)
        } else if ("generic_chat" == notificationSpec.type.getGenericType()) {
            // REPLY action
            val replyAction = NotificationSpec.Action()
            replyAction.title = getString(R.string._pebble_watch_reply)
            replyAction.type = NotificationSpec.Action.TYPE_WEARABLE_REPLY
            notificationSpec.attachedActions.add(replyAction)
        }

        GBApplication.deviceService().onNotification(notificationSpec)
    }

    private fun testNotification() {
        val notificationIntent = Intent(requireContext(), NotificationsDebugFragment::class.java)
        notificationIntent.setPackage(BuildConfig.APPLICATION_ID)
        notificationIntent.setFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                    or Intent.FLAG_ACTIVITY_CLEAR_TASK
        )
        val pendingIntent = PendingIntentUtils.getActivity(
            requireContext(), 0,
            notificationIntent, 0, false
        )

        val remoteInput = RemoteInput.Builder(EXTRA_REPLY)
            .build()

        val replyIntent = Intent(ACTION_REPLY)
        replyIntent.setPackage(BuildConfig.APPLICATION_ID)

        val replyPendingIntent = PendingIntentUtils.getBroadcast(requireContext(), 0, replyIntent, 0, true)

        val action =
            NotificationCompat.Action.Builder(android.R.drawable.ic_input_add, "Reply", replyPendingIntent)
                .addRemoteInput(remoteInput)
                .build()

        val wearableExtender = NotificationCompat.WearableExtender().addAction(action)

        val ncomp: NotificationCompat.Builder = NotificationCompat.Builder(requireContext(), GB.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.test_notification))
            .setContentText(getString(R.string.this_is_a_test_notification_from_gadgetbridge))
            .setTicker(getString(R.string.this_is_a_test_notification_from_gadgetbridge))
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .extend(wearableExtender)

        GB.notify(System.currentTimeMillis().toInt(), ncomp.build(), requireContext())
    }

    companion object {
        const val EXTRA_REPLY: String = "reply"
        const val ACTION_REPLY: String = "nodomain.freeyourgadget.gadgetbridge.DebugActivity.action.reply"

        private val LOG: Logger = LoggerFactory.getLogger(NotificationsDebugFragment::class.java)
    }
}
