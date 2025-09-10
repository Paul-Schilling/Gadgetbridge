/*  Copyright (C) 2023-2024 Gideon Zenz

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

private val LOG = LoggerFactory.getLogger(HealthConnectUtils::class.java)
private var baselineCache: Pair<Instant, Double>? = null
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

    val bodySamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_BODY }
    val skinSamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

    LOG.info("Found ${samples.size} temperature samples, of which ${bodySamples.size} are body and ${skinSamples.size} are skin samples")

    if (bodySamples.isEmpty() && skinSamples.isEmpty()) return

    val records = mutableListOf<Record>()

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
        // The baseline is the average skin temperature over the 3 days preceding the current data slice.
        // To avoid re-querying this for every slice within the same sync operation (which often processes
        // data day-by-day), we cache the calculated baseline. The cache is keyed by the start of the day.
        val dayOfSlice = sliceStart.truncatedTo(ChronoUnit.DAYS)

        val baselineTemp = if (baselineCache?.first == dayOfSlice) {
            baselineCache!!.second
        } else {
            // Calculate baseline based on the 3 days prior to the start of the current slice's day.
            val baselineEnd = dayOfSlice
            val baselineStart = baselineEnd.minus(3, ChronoUnit.DAYS)
            val previousSkinSamples = provider.getAllSamples(baselineStart.toEpochMilli(), baselineEnd.toEpochMilli())
                .filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

            val calculatedBaseline = if (previousSkinSamples.isEmpty()) {
                // Use a default physiological baseline if no historical data is available.
                37.0
            } else {
                previousSkinSamples.map { it.temperature.toDouble() }.average()
            }
            baselineCache = dayOfSlice to calculatedBaseline
            calculatedBaseline
        }

        val recordStartTime = Instant.ofEpochMilli(skinSamples.first().timestamp)
        // Ensure endTime is strictly after the last sample's timestamp and also strictly after startTime.
        val recordEndTime = Instant.ofEpochMilli(skinSamples.last().timestamp).plusMillis(1)

        val deltas = skinSamples.map { sample ->
            val deltaValue = sample.temperature.toDouble() - baselineTemp
            val deltaTimestamp = Instant.ofEpochMilli(sample.timestamp)
            SkinTemperatureRecord.Delta(
                time = deltaTimestamp,
                delta = TemperatureDelta.celsius(deltaValue)
            )
        }

        records.add(
            SkinTemperatureRecord(
                startTime = recordStartTime,
                startZoneOffset = offset,
                endTime = recordEndTime, // Adjusted endTime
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
