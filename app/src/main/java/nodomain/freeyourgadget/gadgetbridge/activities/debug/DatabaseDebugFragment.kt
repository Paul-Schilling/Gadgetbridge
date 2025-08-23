package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.os.Bundle
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.util.GB

class DatabaseDebugFragment: AbstractPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)
    }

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
}
