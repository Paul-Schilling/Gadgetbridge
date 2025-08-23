package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.os.Bundle
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec
import org.slf4j.Logger
import org.slf4j.LoggerFactory

class CallsDebugFragment: AbstractPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)

        // TODO

        val callSpec = CallSpec()
        callSpec.command = CallSpec.CALL_INCOMING
        callSpec.number = "editContent.getText().toString()"
        GBApplication.deviceService().onSetCallState(callSpec)

        callSpec.command = CallSpec.CALL_OUTGOING
        callSpec.number = "editContent.getText().toString()"
        GBApplication.deviceService().onSetCallState(callSpec)

        callSpec.command = CallSpec.CALL_START
        GBApplication.deviceService().onSetCallState(callSpec)

        callSpec.command = CallSpec.CALL_END
        GBApplication.deviceService().onSetCallState(callSpec)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(CallsDebugFragment::class.java)
    }
}
