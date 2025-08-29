/*  Copyright (C) 2024-2025 Ahmad Hasan Mubashshir, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.devices.kospet;

import java.util.regex.Pattern;

import androidx.annotation.NonNull;

import nodomain.freeyourgadget.gadgetbridge.GBException;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.kospet.TankM2DeviceSupport;

public class TankM2Coordinator extends AbstractDeviceCoordinator {
	@Override
	public int getDeviceNameResource() {
		return R.string.devicetype_kospet_tank_m2;
	}

	@Override
	public int getDefaultIconResource() {
		return R.drawable.ic_device_default;
	}

	@Override
	public String getManufacturer() {
		return "KOSPET Technologies";
	}

	@NonNull
	@Override
	public Class<? extends DeviceSupport> getDeviceSupportClass(final GBDevice device)
	{
		return TankM2DeviceSupport.class;
	}

	@Override
	protected Pattern getSupportedDeviceName() {
		return Pattern.compile("^TANK M2$");
	}

	@Override
	public int getBondingStyle() {
		return BONDING_STYLE_NONE;
	}

	@Override
	public boolean supportsMusicInfo(@NonNull GBDevice gbDevice) {
		return true;
	}
}