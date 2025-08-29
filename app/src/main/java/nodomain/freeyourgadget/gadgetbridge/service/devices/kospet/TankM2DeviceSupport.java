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

package nodomain.freeyourgadget.gadgetbridge.service.devices.kospet;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;

import androidx.annotation.NonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.SetDeviceStateAction;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;
import nodomain.freeyourgadget.gadgetbridge.service.devices.kospet.TankM2.Constants;
import nodomain.freeyourgadget.gadgetbridge.service.devices.kospet.TankM2.Commands;
import nodomain.freeyourgadget.gadgetbridge.service.devices.kospet.TankM2.Events;


public class TankM2DeviceSupport extends AbstractBTLESingleDeviceSupport {
	private static final Logger LOG = LoggerFactory.getLogger(TankM2DeviceSupport.class);
	private final HashMap<UUID, Function<byte[], Boolean>> handlers;
	private final Events.Device deviceEvent;

	public TankM2DeviceSupport() {
		super(LOG);
		handlers = new HashMap<>();
		deviceEvent = new Events.Device(this::evaluateGBDeviceEvent);

		addSupportedService(GattService.UUID_SERVICE_BATTERY_SERVICE);
		addSupportedService(GattService.UUID_SERVICE_GENERIC_ATTRIBUTE);
		addSupportedService(GattService.UUID_SERVICE_GENERIC_ACCESS);
		addSupportedService(Constants.Services.DEVICE);
		addSupportedService(Constants.Services.CHANNEL2);
		addSupportedService(Constants.Services.CHANNEL3);
		addSupportedService(Constants.Services.CHANNEL4);
		addSupportedService(Constants.Services.UNKNOWN3);
		addSupportedService(Constants.Services.UNKNOWN4);
		addSupportedService(Constants.Services.UNKNOWN5);

		// base event handlers
		handlers.put(Constants.Characteristics.DEVICE_EVENT, this.deviceEvent::handle);
	}

	@Override
	protected TransactionBuilder initializeDevice(@NonNull TransactionBuilder builder) {
		builder.setDeviceState(GBDevice.State.INITIALIZING);
		builder
			.notify(Constants.Characteristics.DEVICE_EVENT, true)
			.notify(Constants.Characteristics.CHANNEL2NTFY, true)
			.notify(Constants.Characteristics.UNKNOWN_1, true)
			.notify(Constants.Characteristics.UNKNOWN_2, true)
			.notify(Constants.Characteristics.CHANNEL3NTFY, true)
			.notify(Constants.Characteristics.CHANNEL4NTFY, true);

		this
			.requestFirmWare(builder)
			.requestBattery(builder)
			.setTime(builder, BLETypeConversions.createCalendar())
			.done(builder);

		return builder;
	}

	private void done(@NonNull TransactionBuilder builder) {
		builder.setDeviceState(GBDevice.State.INITIALIZED);
	}

	private TankM2DeviceSupport requestFirmWare(@NonNull TransactionBuilder builder) {
		builder.write(Constants.Characteristics.DEVICE_INFO,
		              Commands.get(Commands.Device.FIRMWARE));
		return this;
	}

	private TankM2DeviceSupport requestBattery(@NonNull TransactionBuilder builder) {
		builder.write(Constants.Characteristics.DEVICE_INFO,
		              Commands.get(Commands.Device.BATTERY));
		return this;
	}

	@Override
	public boolean useAutoConnect() {
		return true;
	}

	private TankM2DeviceSupport setTime(TransactionBuilder builder, Calendar timestamp) {
		final byte[] year = BLETypeConversions.fromUint16(timestamp.get(Calendar.YEAR));
		builder.write(Constants.Characteristics.DEVICE_INFO,
		              Commands.get(Commands.Device.CALENDAR, new byte[] {
		                               year[1],
		                               year[0],
		                               BLETypeConversions.fromUint8(timestamp.get(Calendar.MONTH) + 1),
		                               BLETypeConversions.fromUint8(timestamp.get(Calendar.DATE)),
		                               BLETypeConversions.fromUint8(timestamp.get(Calendar.HOUR_OF_DAY)),
		                               BLETypeConversions.fromUint8(timestamp.get(Calendar.MINUTE)),
		                               BLETypeConversions.fromUint8(timestamp.get(Calendar.SECOND)),
		                           }));
		return this;
	}

	@Override
	public void onSetTime()
	{
		super.onSetTime();
		final Calendar now = BLETypeConversions.createCalendar();
		try {
			setTime(performInitialized("Set Date & Time"), now);
		} catch (IOException e) {
			LOG.error("IOException", e);
		}
	}

	@Override
	public boolean onCharacteristicChanged(BluetoothGatt gatt, @NonNull BluetoothGattCharacteristic characteristic,
										   byte[] value) {
		UUID uuid = characteristic.getUuid();

		if(handlers.containsKey(uuid))
			return  Objects.requireNonNull(handlers.get(uuid)).apply(value);

		LOG.info("Characteristic changed\nUUID: {}\n\tValue: {}",
		         uuid, StringUtils.bytesToHex(value));
		return super.onCharacteristicChanged(gatt, characteristic, value);
	}

	@Override
	public void onSetMusicInfo(MusicSpec musicSpec) {
		super.onSetMusicInfo(musicSpec);
		try {
			performInitialized("setMusicInfo")
				.write(Constants.Characteristics.CHANNEL2_CMD,
					   Commands.get_with_length(Commands.Channel2.MUSIC_TRACK, musicSpec.track.getBytes()))
				.queue();
		} catch (final Exception e) {
			LOG.error("Unable to Send Music State", e);
		}
	}

	@Override
	public void onFindPhone(boolean start) {
		super.onFindPhone(start);
	}
}