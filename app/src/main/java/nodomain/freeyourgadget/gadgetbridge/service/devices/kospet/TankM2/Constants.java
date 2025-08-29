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

import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLEDeviceSupport;


public final class Constants
{
	public static final UUID   CONFIG_DSC = make_uuid("2902");
	public static class Services {
		public static final UUID DEVICE = make_uuid("55FF");
		public static final UUID CHANNEL2 = make_uuid("56FF");
		public static final UUID CHANNEL3 = make_uuid("60FF");
		public static final UUID CHANNEL4 = make_uuid("61FF");
		public static final UUID UNKNOWN3 = make_private_uuid("D0FF");
		public static final UUID UNKNOWN4 = make_private_uuid("6287");
		public static final UUID UNKNOWN5 = make_private_uuid("02FD");
	}
	public static final class Characteristics {
		// 1800
		public static final UUID UNKNOWN_1 = make_uuid("2AA6");
		// 1801
		public static final UUID UNKNOWN_2 = make_uuid("2B3A");
		// 55FF
		public static final UUID DEVICE_INFO  = make_uuid("33F1");
		public static final UUID DEVICE_EVENT = make_uuid("33F2");
		// 56FF
		public static final UUID CHANNEL2_CMD = make_uuid("34F1");
		public static final UUID CHANNEL2NTFY = make_uuid("34F2");
		// 60FF
		public static final UUID CHANNEL3_CMD = make_uuid("6001");
		public static final UUID CHANNEL3NTFY = make_uuid("6002");
		// 61FF
		public static final UUID CHANNEL4_CMD = make_uuid("6101");
		public static final UUID CHANNEL4NTFY = make_uuid("6102");
	}

	private static UUID make_uuid(String str) {
		return UUID.fromString(String.format(AbstractBTLEDeviceSupport.BASE_UUID, str));
	}

	private static UUID make_private_uuid(String str) {
		return UUID.fromString(String.format("0000%s-3c17-d293-8e48-14fe2e4da212", str));
	}
}