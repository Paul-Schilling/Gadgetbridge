/*  Copyright (C) 2025 Gideon Zenz
    This file is part of Gadgetbridge.
    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of a GNU Affero General Public License as published
    by the a Software Foundation, either version 3 of the License, or
    (at your option) any later version.
    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.
    You on should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

internal suspend fun syncTemperature(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant
) {
    val provider = gbDevice.deviceCoordinator.getTemperatureSampleProvider(gbDevice, db.daoSession) ?: return
    val samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
    LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Found ${samples.size} temperature samples")

    if (samples.isEmpty()) return

    val records = mutableListOf<Record>()

    val bodySamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_BODY }
    val skinSamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

    // Process BODY samples
    for (sample in bodySamples) {
        records.add(
            BodyTemperatureRecord(
                time = Instant.ofEpochMilli(sample.timestamp),
                zoneOffset = offset,
                temperature = Temperature.celsius(sample.temperature.toDouble()),
                measurementLocation = sample.temperatureLocation,
                metadata = metadata
            )
        )
    }

    // Process SKIN samples
    if (skinSamples.isNotEmpty()) {
        // TODO: don't repeatedly query the 3 days from db for speed improvement
        val threeDaysAgo = sliceStart.minus(3, ChronoUnit.DAYS)
        val previousSkinSamples = provider.getAllSamples(threeDaysAgo.toEpochMilli(), sliceStart.toEpochMilli())
            .filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

        val baselineTemp = if (previousSkinSamples.isEmpty()) {
            37.0
        } else {
            previousSkinSamples.map { it.temperature.toDouble() }.average()
        }

        val deltas = skinSamples.map { sample ->
            val deltaValue = sample.temperature.toDouble() - baselineTemp
            SkinTemperatureRecord.Delta(
                time = Instant.ofEpochMilli(sample.timestamp),
                delta = TemperatureDelta.celsius(deltaValue)
            )
        }

        records.add(
            SkinTemperatureRecord(
                startTime = Instant.ofEpochMilli(skinSamples.first().timestamp),
                startZoneOffset = offset,
                endTime = Instant.ofEpochMilli(skinSamples.last().timestamp),
                endZoneOffset = offset,
                deltas = deltas,
                baseline = Temperature.celsius(baselineTemp),
                metadata = metadata
            )
        )
    }

    // AMBIENT and UNKNOWN are skipped as they are not supported by Health Connect
    HealthConnectUtils.insertRecords(records, healthConnectClient)
}
