package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import androidx.preference.Preference
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.Widget
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.WidgetPreferenceStorage

class WidgetsDebugFragment: AbstractPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)

        findPreference<Preference>("pref_debug_widgets_show")?.setOnPreferenceClickListener {
            showAllRegisteredAppWidgets()
            true
        }

        findPreference<Preference>("pref_debug_widgets_delete")?.setOnPreferenceClickListener {
            unregisterAllRegisteredAppWidgets()
            true
        }

        findPreference<Preference>("pref_debug_widgets_prefs_show")?.setOnPreferenceClickListener {
            showAppWidgetsPrefs()
            true
        }

        findPreference<Preference>("pref_debug_widgets_prefs_delete")?.setOnPreferenceClickListener {
            deleteWidgetsPrefs()
            true
        }
    }

    private fun deleteWidgetsPrefs() {
        val widgetPreferenceStorage = WidgetPreferenceStorage()
        widgetPreferenceStorage.deleteWidgetsPrefs(requireContext())
        widgetPreferenceStorage.showAppWidgetsPrefs(requireContext())
    }

    private fun showAppWidgetsPrefs() {
        val widgetPreferenceStorage = WidgetPreferenceStorage()
        widgetPreferenceStorage.showAppWidgetsPrefs(requireContext())
    }

    private fun showAllRegisteredAppWidgets() {
        //https://stackoverflow.com/questions/17387191/check-if-a-widget-is-exists-on-homescreen-using-appwidgetid

        val appWidgetManager = AppWidgetManager.getInstance(requireContext())
        val appWidgetHost = AppWidgetHost(requireContext(), 1) // for removing phantoms
        val appWidgetIDs = appWidgetManager.getAppWidgetIds(ComponentName(requireContext(), Widget::class.java))
        GB.toast("Number of registered app widgets: " + appWidgetIDs.size, Toast.LENGTH_SHORT, GB.INFO)
        for (appWidgetID in appWidgetIDs) {
            GB.toast("Widget: " + appWidgetID, Toast.LENGTH_SHORT, GB.INFO)
        }
    }

    private fun unregisterAllRegisteredAppWidgets() {
        //https://stackoverflow.com/questions/17387191/check-if-a-widget-is-exists-on-homescreen-using-appwidgetid

        val appWidgetManager = AppWidgetManager.getInstance(requireContext())
        val appWidgetHost = AppWidgetHost(requireContext(), 1) // for removing phantoms
        val appWidgetIDs = appWidgetManager.getAppWidgetIds(ComponentName(requireContext(), Widget::class.java))
        GB.toast("Number of registered app widgets: " + appWidgetIDs.size, Toast.LENGTH_SHORT, GB.INFO)
        for (appWidgetID in appWidgetIDs) {
            appWidgetHost.deleteAppWidgetId(appWidgetID)
            GB.toast("Removing widget: " + appWidgetID, Toast.LENGTH_SHORT, GB.INFO)
        }
    }
}
