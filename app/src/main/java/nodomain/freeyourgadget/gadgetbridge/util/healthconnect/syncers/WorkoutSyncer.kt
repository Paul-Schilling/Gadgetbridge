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
import androidx.health.connect.client.permission.HealthPermission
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

private val LOG = LoggerFactory.getLogger("WorkoutSyncer")

@SuppressLint("RestrictedApi")
internal suspend fun syncWorkouts(
    context: Context,
    offset: ZoneOffset,
    deviceSamples: List<ActivitySample>,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant, // Represents the start of the current processing window from HealthConnectUtils
    sliceEnd: Instant,   // Represents the end of the current processing window (less relevant for workout selection now)
    grantedPermissions: Set<String>
) {
    if (HealthPermission.getWritePermission(ExerciseSessionRecord::class) !in grantedPermissions) {
        LOG.info("Skipping Workout sync; ExerciseSessionRecord permission not granted.")
        return
    }

    val stepAnalysis = StepAnalysis()
    val workouts = stepAnalysis.calculateStepSessions(deviceSamples)
    LOG.info("Found ${workouts.size} potential workouts from samples overlapping with current slice processing window.")

    for (workout in workouts) {
        val workoutStartInstant = workout.startTime.toInstant()
        val workoutEndInstant = workout.endTime.toInstant()

        // Sync workouts that start at or after the current slice's start time.
        // This ensures a workout is processed by the slice in which it begins.
        if (!workoutStartInstant.isBefore(sliceStart)) {
            LOG.info("Syncing workout (Type: ${workout.activityKind}, Start: $workoutStartInstant, End: $workoutEndInstant) as it started at or after sliceStart: $sliceStart")
            
            val records = mutableListOf<Record>()
            records.add(
                ExerciseSessionRecord(
                    startTime = workoutStartInstant, // Use actual workout start
                    startZoneOffset = offset,
                    endTime = workoutEndInstant,   // Use actual workout end
                    endZoneOffset = offset,
                    exerciseType = mapActivityKindToExerciseType(workout.activityKind),
                    title = workout.activityKind.getLabel(context),
                    metadata = metadata
                )
            )

            if (workout.distance > 0) {
                if (HealthPermission.getWritePermission(DistanceRecord::class) in grantedPermissions) {
                    records.add(
                        DistanceRecord(
                            startTime = workoutStartInstant, // Use actual workout start
                            startZoneOffset = offset,
                            endTime = workoutEndInstant,   // Use actual workout end
                            endZoneOffset = offset,
                            distance = Length.meters(workout.distance.toDouble()),
                            metadata = metadata
                        )
                    )
                } else {
                    LOG.info("Skipping DistanceRecord for workout session ${workout.activityKind.getLabel(context)} at $workoutStartInstant; specific permission not granted.")
                }
            }
            if (records.isNotEmpty()) {
                HealthConnectUtils.insertRecords(records, healthConnectClient)
            }
        } else {
            LOG.debug("Skipping workout (Type: ${workout.activityKind}, Start: $workoutStartInstant) as it started before current sliceStart: $sliceStart")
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
