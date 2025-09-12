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
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.activities.charts.SleepAnalysis
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("SleepSyncer") // Changed logger to be specific
internal suspend fun syncSleep(
    offset: ZoneOffset,
    deviceSamples: List<ActivitySample>,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    if (HealthPermission.getWritePermission(SleepSessionRecord::class) !in grantedPermissions) {
        LOG.info("Skipping Sleep sync; SleepSessionRecord permission not granted.")
        return
    }

    if (deviceSamples.isEmpty()) return

    val sleepSessions = mutableListOf<List<ActivitySample>>()
    val currentSession = mutableListOf<ActivitySample>()

    deviceSamples.forEach { sample ->
        if (isSleep(sample.kind)) {
            if (currentSession.isNotEmpty()) {
                val timeDiff = sample.timestamp - currentSession.last().timestamp
                if (timeDiff > SleepAnalysis.MAX_WAKE_PHASE_LENGTH) {
                    if (currentSession.last().timestamp - currentSession.first().timestamp > SleepAnalysis.MIN_SESSION_LENGTH) {
                        sleepSessions.add(ArrayList(currentSession))
                    }
                    currentSession.clear()
                }
            }
            currentSession.add(sample)
        } else {
            if (currentSession.isNotEmpty() && currentSession.last().timestamp - currentSession.first().timestamp > SleepAnalysis.MIN_SESSION_LENGTH) {
                sleepSessions.add(ArrayList(currentSession))
            }
            currentSession.clear()
        }
    }
    if (currentSession.isNotEmpty() && currentSession.last().timestamp - currentSession.first().timestamp > SleepAnalysis.MIN_SESSION_LENGTH) {
        sleepSessions.add(currentSession)
    }

    LOG.info("Found ${sleepSessions.size} potential sleep sessions")

    for (sessionSamples in sleepSessions) {
        if (sessionSamples.size < 2) continue

        val sessionStart = Instant.ofEpochSecond(sessionSamples.first().timestamp.toLong())
        val sessionEnd = Instant.ofEpochSecond(sessionSamples.last().timestamp.toLong())

        if (sessionStart.isBefore(sliceEnd) && sessionEnd.isAfter(sliceStart)) {
            LOG.info("Syncing sleep session from $sessionStart to $sessionEnd")

            val stages = mutableListOf<SleepSessionRecord.Stage>()
            if (sessionSamples.size > 1) {
                var i = 0
                while (i < sessionSamples.size - 1) {
                    val stageType = mapActivityKindToSleepStage(sessionSamples[i].kind)
                    var j = i + 1
                    while (j < sessionSamples.size - 1 && mapActivityKindToSleepStage(sessionSamples[j].kind) == stageType) {
                        j++
                    }
                    val stageStartInstant = Instant.ofEpochSecond(sessionSamples[i].timestamp.toLong())
                    val stageEndInstant = Instant.ofEpochSecond(sessionSamples[j].timestamp.toLong())
                    if (stageType != SleepSessionRecord.STAGE_TYPE_UNKNOWN && stageEndInstant.isAfter(stageStartInstant)) {
                        stages.add(SleepSessionRecord.Stage(stageStartInstant, stageEndInstant, stageType))
                    }
                    i = j
                }
            }

            if (stages.isEmpty()) {
                LOG.warn("No sleep stages found for session")
                continue
            }

            val recordStart = stages.first().startTime
            val recordEnd = stages.last().endTime

            try {
                val sessionRecord = SleepSessionRecord(
                    startTime = recordStart,
                    startZoneOffset = offset,
                    endTime = recordEnd,
                    endZoneOffset = offset,
                    title = "Sleep Session",
                    notes = null,
                    stages = stages,
                    metadata = metadata
                )
                HealthConnectUtils.insertRecords(listOf(sessionRecord), healthConnectClient)
            } catch (e: IllegalArgumentException) {
                LOG.error("Could not create SleepSessionRecord for session", e)
            }
        } else {
            LOG.debug("Skipping sleep session outside of slice")
        }
    }
}

private fun isSleep(kind: ActivityKind): Boolean {
    return kind == ActivityKind.DEEP_SLEEP ||
            kind == ActivityKind.LIGHT_SLEEP ||
            kind == ActivityKind.REM_SLEEP ||
            kind == ActivityKind.AWAKE_SLEEP
}

private fun mapActivityKindToSleepStage(activityKind: ActivityKind): Int {
    return when (activityKind) {
        ActivityKind.DEEP_SLEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        ActivityKind.LIGHT_SLEEP -> SleepSessionRecord.STAGE_TYPE_LIGHT
        ActivityKind.REM_SLEEP -> SleepSessionRecord.STAGE_TYPE_REM
        ActivityKind.AWAKE_SLEEP -> SleepSessionRecord.STAGE_TYPE_AWAKE
        else -> SleepSessionRecord.STAGE_TYPE_UNKNOWN
    }
}
