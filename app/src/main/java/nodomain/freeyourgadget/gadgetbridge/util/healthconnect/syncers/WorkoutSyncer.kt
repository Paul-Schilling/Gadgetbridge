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

import android.annotation.SuppressLint
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StepAnalysis
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

@SuppressLint("RestrictedApi")
internal suspend fun syncWorkouts(
    context: Context,
    offset: ZoneOffset,
    deviceSamples: List<ActivitySample>,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant
) {
    val stepAnalysis = StepAnalysis()
    val workouts = stepAnalysis.calculateStepSessions(deviceSamples)
    LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Found ${workouts.size} potential workouts")

    for (workout in workouts) {
        val workoutStart = workout.startTime.toInstant()
        val workoutEnd = workout.endTime.toInstant()
        // Sync sessions that overlap with the current slice
        if (workoutStart.isBefore(sliceEnd) && workoutEnd.isAfter(sliceStart)) {
            LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Syncing workout: $workout")
            val start = workout.startTime.toInstant()
            val end = workout.endTime.toInstant()

            val records = mutableListOf<Record>()
            records.add(
                ExerciseSessionRecord(
                    startTime = start,
                    startZoneOffset = offset,
                    endTime = end,
                    endZoneOffset = offset,
                    exerciseType = mapActivityKindToExerciseType(workout.activityKind),
                    title = workout.activityKind.getLabel(context),
                    metadata = metadata
                )
            )

            if (workout.distance > 0) {
                records.add(
                    DistanceRecord(
                        startTime = start,
                        startZoneOffset = offset,
                        endTime = end,
                        endZoneOffset = offset,
                        distance = Length.meters(workout.distance.toDouble()),
                        metadata = metadata
                    )
                )
            }
            HealthConnectUtils.insertRecords(records, healthConnectClient)
        } else {
            LoggerFactory.getLogger(HealthConnectUtils::class.java).debug("Skipping workout outside of slice: $workout")
        }
    }
}

private fun mapActivityKindToExerciseType(activityKind: ActivityKind): Int {
    return when (activityKind) {
        ActivityKind.RUNNING -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        ActivityKind.WALKING -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        ActivityKind.SWIMMING -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
        ActivityKind.CYCLING -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    }
}
