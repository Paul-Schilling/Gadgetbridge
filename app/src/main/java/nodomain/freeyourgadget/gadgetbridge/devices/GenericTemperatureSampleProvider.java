/*  Copyright (C) 2025  Thomas Kuehne
    Copyright (C) 2023-2024 Alicia Hormann (Original AbstractTemperatureSample)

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

package nodomain.freeyourgadget.gadgetbridge.devices;

import androidx.annotation.NonNull;

import de.greenrobot.dao.AbstractDao;
import de.greenrobot.dao.Property;
import nodomain.freeyourgadget.gadgetbridge.entities.AbstractTemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
// import nodomain.freeyourgadget.gadgetbridge.entities.GenericTemperatureSample; // No longer directly used here for return types
// import nodomain.freeyourgadget.gadgetbridge.entities.GenericTemperatureSampleDao; // No longer directly used here
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public abstract class GenericTemperatureSampleProvider<T extends AbstractTemperatureSample> extends AbstractTimeSampleProvider<T> {
    public GenericTemperatureSampleProvider(final GBDevice device, final DaoSession session) {
        super(device, session);
    }

    @NonNull
    @Override
    public abstract AbstractDao<T, ?> getSampleDao();

    @NonNull
    @Override
    protected abstract Property getTimestampSampleProperty();

    @NonNull
    @Override
    protected abstract Property getDeviceIdentifierSampleProperty();

    @Override
    public abstract T createSample();
}
