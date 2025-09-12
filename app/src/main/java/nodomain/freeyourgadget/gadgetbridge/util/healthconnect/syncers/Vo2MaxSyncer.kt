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
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Volume
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("Vo2MaxSyncer") // Changed logger

internal suspend fun syncVo2Max(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    if (HealthPermission.getWritePermission(Vo2MaxRecord::class) !in grantedPermissions) {
        LOG.info("Skipping VO2Max sync; Vo2MaxRecord permission not granted.")
        return
    }

    val provider = gbDevice.deviceCoordinator.getVo2MaxSampleProvider(gbDevice, db.daoSession) ?: return
    val samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
    LOG.info("Found ${samples.size} vo2max samples")
    val records = mutableListOf<Record>()
    for (sample in samples) {
        val timestamp = Instant.ofEpochMilli(sample.timestamp)
        records.add(
            Vo2MaxRecord(
                time = timestamp,
                zoneOffset = offset,
                vo2MillilitersPerMinuteKilogram = Volume.milliliters(sample.value.toDouble()).inMilliliters,
                measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_METABOLIC_CART, // TODO should be read from provider
                metadata = metadata
            )
        )
    }
    if (records.isNotEmpty()) {
        HealthConnectUtils.insertRecords(records, healthConnectClient)
    }
}
