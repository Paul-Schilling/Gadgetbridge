/*  Copyright (C) 2025 Gideon Zenz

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission // Added import
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("Spo2Syncer") // Changed logger

internal suspend fun syncSpo2(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    if (HealthPermission.getWritePermission(OxygenSaturationRecord::class) !in grantedPermissions) {
        LOG.info("Skipping SpO2 sync; OxygenSaturationRecord permission not granted.")
        return
    }

    val provider = gbDevice.deviceCoordinator.getSpo2SampleProvider(gbDevice, db.daoSession) ?: return
    val samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
    LOG.info("Found ${samples.size} spo2 samples")
    val records = mutableListOf<Record>()
    for (sample in samples) {
        val timestamp = Instant.ofEpochMilli(sample.timestamp)
        records.add(
            OxygenSaturationRecord(
                time = timestamp,
                zoneOffset = offset,
                percentage = Percentage(sample.spo2.toDouble()),
                metadata = metadata
            )
        )
    }
    if (records.isNotEmpty()) {
        HealthConnectUtils.insertRecords(records, healthConnectClient)
    }
}
