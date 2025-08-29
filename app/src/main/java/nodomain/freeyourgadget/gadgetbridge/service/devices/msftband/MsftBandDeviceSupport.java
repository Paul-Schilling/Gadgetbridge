/*  Copyright (C) 2022-2025 ITCactus, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.msftband;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.serial.AbstractSerialDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.serial.GBDeviceIoThread;
import nodomain.freeyourgadget.gadgetbridge.service.serial.GBDeviceProtocol;

/**
 * MSFT Band support with classic bluetooth
 * WIP. works:
 * - NO fetaure support implemented for classic bluetooth!
 */
public class MsftBandDeviceSupport extends AbstractSerialDeviceSupport {

    /**
     * Attempts to establish a connection to the device. Implementations may perform
     * the connection in a synchronous or asynchronous way.
     * Returns true if a connection attempt was made. If the implementation is synchronous
     * it may also return true if the connection was successfully established, however
     * callers shall not rely on that.
     * <p/>
     * The actual connection state change (successful or not) will be reported via the
     * #getDevice device as a device change Intent.
     *
     * @see #connectFirstTime()
     * @see GBDevice#ACTION_DEVICE_CHANGED
     */
    @Override
    public boolean connect() {
        getDeviceProtocol();
        getDeviceIOThread().start();
        return true;
    }

    /**
     * Returns true if a connection attempt shall be made automatically whenever
     * needed (e.g. when a notification shall be sent to the device while not connected.
     */
    @Override
    public boolean useAutoConnect() {
        return false;
    }

    /**
     * Factory method to create the device specific GBDeviceProtocol instance to be used.
     */
    @Override
    protected GBDeviceProtocol createDeviceProtocol() {
        return new MsftBandProtocol(getDevice());
    }

    /**
     * Factory method to create the device specific GBDeviceIoThread instance to be used.
     */
    @Override
    protected GBDeviceIoThread createDeviceIOThread() {
        return new MsftBandIOThread(getDevice(), getContext(), (MsftBandProtocol) createDeviceProtocol(), this, getBluetoothAdapter());
    }
}
