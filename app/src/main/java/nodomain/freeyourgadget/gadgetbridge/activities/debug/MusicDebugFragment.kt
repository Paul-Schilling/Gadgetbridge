package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.os.Bundle
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec
import org.slf4j.Logger
import org.slf4j.LoggerFactory

class MusicDebugFragment: AbstractPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_main, rootKey)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun sendMusic() {
        val musicSpec = MusicSpec()
        val testString = "editContent.getText().toString()"
        musicSpec.artist = testString + "(artist)"
        musicSpec.album = testString + "(album)"
        musicSpec.track = testString + "(track)"
        musicSpec.duration = 10
        musicSpec.trackCount = 5
        musicSpec.trackNr = 2

        GBApplication.deviceService().onSetMusicInfo(musicSpec)

        val stateSpec = MusicStateSpec()
        stateSpec.position = 0
        stateSpec.state = 0x01 // playing
        stateSpec.playRate = 100
        stateSpec.repeat = 1
        stateSpec.shuffle = 1

        GBApplication.deviceService().onSetMusicState(stateSpec)
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(MusicDebugFragment::class.java)
    }
}
