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

import android.util.Pair;

import androidx.annotation.NonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

public final class Events {
	/** @noinspection rawtypes*/
	public static final class Device {
		private static final class Event {
			public static final byte BATTERY  = (byte) 0xA2;
			public static final byte BUTTON   = (byte) 0xD1;
			public static final byte CALENDAR = (byte) 0xA3;
			public static final byte FIRMWARE = (byte) 0xA1;
		}

		private static final Logger LOG = LoggerFactory.getLogger(Device.class);
		private final HashMap<Byte, Function<byte[], GBDeviceEvent>> events;
		private final HashMap<Integer, Pair<Class, Enum>> buttons;
		private final HashMap<Byte, Boolean> ignoredEvents;
		private final Consumer<GBDeviceEvent> handler;

		public Device (Consumer<GBDeviceEvent> cb) {
			handler = cb;
			buttons = new HashMap<>();
			events = new HashMap<>();
			ignoredEvents = new HashMap<>();

			events.put(Event.FIRMWARE, this::emitFirmware);
			events.put(Event.BUTTON,   this::emitButton);
			events.put(Event.BATTERY,  this::emitBattery);
			ignoredEvents.put(Event.CALENDAR, true);

			buttons.put(7,  Pair.create(GBDeviceEventMusicControl.class, GBDeviceEventMusicControl.Event.PLAYPAUSE)); // actually PLAY
			buttons.put(8,  Pair.create(GBDeviceEventMusicControl.class, GBDeviceEventMusicControl.Event.NEXT));
			buttons.put(9,  Pair.create(GBDeviceEventMusicControl.class, GBDeviceEventMusicControl.Event.PREVIOUS));
			buttons.put(13, Pair.create(GBDeviceEventMusicControl.class, GBDeviceEventMusicControl.Event.VOLUMEUP));
			buttons.put(14, Pair.create(GBDeviceEventMusicControl.class, GBDeviceEventMusicControl.Event.VOLUMEDOWN));
			buttons.put(10, Pair.create(   GBDeviceEventFindPhone.class, GBDeviceEventFindPhone.Event.START));
		}

		public boolean handle(byte[] data) {
			if (data.length == 0 || ! events.containsKey(data[0]) || Boolean.TRUE.equals(ignoredEvents.getOrDefault(data[0], false))) {
				if (data.length > 0 && Boolean.FALSE.equals(ignoredEvents.getOrDefault(data[0], false)))
					LOG.debug("Unknown DeviceEvent: {}, {}", data[0], StringUtils.bytesToHex(Arrays.copyOfRange(data, 1, data.length)));
				return false;
			}

			Function<byte[], GBDeviceEvent> handler =  Objects.requireNonNull(events.get(data[0]));
			GBDeviceEvent event = handler.apply(Arrays.copyOfRange(data, 1, data.length));
			this.handler.accept(event);
			return true;
		}

		@NonNull
		private GBDeviceEvent emitFirmware(byte[] data) {
			GBDeviceEventVersionInfo event = new GBDeviceEventVersionInfo();
			event.fwVersion = new String(data);
			return event;
		}

		private GBDeviceEvent emitBattery(byte[] data) {
			GBDeviceEventBatteryInfo event = new GBDeviceEventBatteryInfo();
			event.level = data[0];
			return event;
		}

		private GBDeviceEvent emitButton(byte[] data) {
			if(buttons.containsKey((int) data[0])) {
				Pair<Class, Enum> eventDef = Objects.requireNonNull(buttons.get((int) data[0]));
				try {
					Object object = eventDef.first.newInstance();
					Field field = eventDef.first.getDeclaredField("event");
					field.set(object, eventDef.second);
					return ((GBDeviceEvent) object);
				} catch (IllegalAccessException | InstantiationException | NoSuchFieldException e) {
					LOG.debug("Runtime Error", e);
				}
			} else LOG.debug("Unknown DeviceButtonEvent: {}", StringUtils.bytesToHex(data));
			return new GBDeviceEventMusicControl();
		}
	}
}