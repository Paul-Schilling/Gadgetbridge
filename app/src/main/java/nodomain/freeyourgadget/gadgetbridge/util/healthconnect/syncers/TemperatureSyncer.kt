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

private val LOG = LoggerFactory.getLogger("TemperatureSyncer") // Changed logger
private var baselineCache: Pair<Instant, Double>? = null // This cache is file-scoped

internal suspend fun syncTemperature(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    val canWriteBodyTemp = HealthPermission.getWritePermission(BodyTemperatureRecord::class) in grantedPermissions
    val canWriteSkinTemp = HealthPermission.getWritePermission(SkinTemperatureRecord::class) in grantedPermissions

    if (!canWriteBodyTemp && !canWriteSkinTemp) {
        LOG.info("Skipping Temperature sync; relevant permissions (Body, Skin) not granted.")
        return
    }

    val provider = gbDevice.deviceCoordinator.getTemperatureSampleProvider(gbDevice, db.daoSession) ?: return
    val samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())

    val bodySamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_BODY }
    val skinSamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

    LOG.info("Found ${samples.size} temperature samples: ${bodySamples.size} body, ${skinSamples.size} skin.")

    val records = mutableListOf<Record>()

    // Process BODY samples
    if (canWriteBodyTemp) {
        if (bodySamples.isNotEmpty()) {
            LOG.info("Processing ${bodySamples.size} body temperature samples.")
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
        }
    } else {
        if (bodySamples.isNotEmpty()) { // Log only if there was data we skipped
            LOG.info("Skipping BodyTemperatureRecord sync for ${bodySamples.size} samples; specific permission not granted.")
        }
    }

    // Process SKIN samples
    if (canWriteSkinTemp) {
        if (skinSamples.isNotEmpty()) {
            LOG.info("Processing ${skinSamples.size} skin temperature samples.")
            // The baseline is the average skin temperature over the 3 days preceding the current data slice.
            val dayOfSlice = sliceStart.truncatedTo(ChronoUnit.DAYS)

            val baselineTemp = if (baselineCache?.first == dayOfSlice) {
                baselineCache!!.second
            } else {
                val baselineEnd = dayOfSlice
                val baselineStart = baselineEnd.minus(3, ChronoUnit.DAYS)
                val previousSkinSamples = provider.getAllSamples(baselineStart.toEpochMilli(), baselineEnd.toEpochMilli())
                    .filter { it.temperatureType == TemperatureSample.TYPE_SKIN }

                val calculatedBaseline = if (previousSkinSamples.isEmpty()) {
                    37.0 // Default physiological baseline
                } else {
                    previousSkinSamples.map { it.temperature.toDouble() }.average()
                }
                baselineCache = dayOfSlice to calculatedBaseline
                calculatedBaseline
            }

            val recordStartTime = Instant.ofEpochMilli(skinSamples.first().timestamp)
            val recordEndTime = Instant.ofEpochMilli(skinSamples.last().timestamp).plusMillis(1) // Ensure end is after start

            if (recordEndTime.isAfter(recordStartTime)) { // Ensure valid time range for the record itself
                val deltas = skinSamples.mapNotNull { sample ->
                    val deltaValue = sample.temperature.toDouble() - baselineTemp
                    val deltaTimestamp = Instant.ofEpochMilli(sample.timestamp)
                    // Ensure delta time is within record start/end for validity, though usually guaranteed by sample selection
                    if (!deltaTimestamp.isBefore(recordStartTime) && !deltaTimestamp.isAfter(recordEndTime)) {
                        SkinTemperatureRecord.Delta(
                            time = deltaTimestamp,
                            delta = TemperatureDelta.celsius(deltaValue)
                        )
                    } else null
                }
                if (deltas.isNotEmpty()) {
                    records.add(
                        SkinTemperatureRecord(
                            startTime = recordStartTime,
                            startZoneOffset = offset,
                            endTime = recordEndTime,
                            endZoneOffset = offset,
                            deltas = deltas,
                            baseline = Temperature.celsius(baselineTemp),
                            metadata = metadata
                        )
                    )
                }
            } else {
                LOG.warn("Skipping skin temperature record creation as start time {} is not before end time {}.", recordStartTime, recordEndTime)
            }
        }
    } else {
        if (skinSamples.isNotEmpty()) { // Log only if there was data we skipped
            LOG.info("Skipping SkinTemperatureRecord sync for ${skinSamples.size} samples; specific permission not granted.")
        }
    }

    // AMBIENT is skipped as it is not supported by Health Connect
    if (records.isNotEmpty()) {
        HealthConnectUtils.insertRecords(records, healthConnectClient)
    }
}
