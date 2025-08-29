/*  Copyright (C) 2024 Ahmad Hasan Mubashshir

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.kospet.TankM2;

import androidx.annotation.Nullable;

import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;

public final class Commands {
	public static final class Device {
		public static final byte FIRMWARE = (byte) 0xA1;
		public static final byte BATTERY  = (byte) 0xA2;
		public static final byte CALENDAR = (byte) 0xA3;
	}

	public static final class Channel2 {
		public static final byte[] MUSIC_TRACK = new byte[] { 0x3a, 0x06 };
	}

	public static byte[] get(byte[] command) {
		return get(command, null);
	}

	public static byte[] get(byte command) {
		return get(new byte[] {command});
	}

	public static byte[] get(byte[] command, byte len) {
		return get(command, new byte[] {len});
	}

	public static byte[] get(byte command, byte[] args) {
		return get(new byte[] {command}, args);
	}

	public static byte[] get(byte[] command, @Nullable byte[] args) {
		if (args == null)
			return command;
		else
			return BLETypeConversions.join(command, args);
	}

	public static byte[] get_with_length(byte[] command, byte[] args)
	{
		args = BLETypeConversions.join(new byte[] {(byte) args.length}, args);
		return get(command, args);
	}
}
