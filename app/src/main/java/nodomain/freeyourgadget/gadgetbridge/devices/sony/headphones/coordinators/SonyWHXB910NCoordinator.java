/*  Copyright (C) 2021-2025 Daniel Dakhno, José Rebelo, Petr Vaněk, Thomas Kuehne

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.sony.headphones.coordinators;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.sony.headphones.SonyHeadphonesCapabilities;
import nodomain.freeyourgadget.gadgetbridge.devices.sony.headphones.SonyHeadphonesCoordinator;

public class SonyWHXB910NCoordinator extends SonyHeadphonesCoordinator {
    @Override
    protected Pattern getSupportedDeviceName() {
        return Pattern.compile("WH-XB910N*");
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_sony_wh_xb910n;
    }


    @Override
    public Set<SonyHeadphonesCapabilities> getCapabilities() {
        return new HashSet<>(Arrays.asList(
                SonyHeadphonesCapabilities.AmbientSoundControl, // Ambient Sound Level doesn't work, it sets the Ambient sound level to 150 in the Sony app.
                SonyHeadphonesCapabilities.BatterySingle,
                SonyHeadphonesCapabilities.VoiceNotifications,
                SonyHeadphonesCapabilities.EqualizerWithCustomBands,
                SonyHeadphonesCapabilities.PowerOffFromPhone,
                SonyHeadphonesCapabilities.AutomaticPowerOffByTime,
                SonyHeadphonesCapabilities.AudioUpsampling

//                SonyHeadphonesCapabilities.AmbientSoundControlButtonMode, // Doesn't work
//                SonyHeadphonesCapabilities.WindNoiseReduction, // Changing mode doesn't work when this is enabled
//                SonyHeadphonesCapabilities.Volume, // Doesn't work
        ));
    }
}