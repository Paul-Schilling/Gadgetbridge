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

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import java.time.Instant
import java.time.ZoneOffset

/**
 * Interface for synchronizing specific data types from Gadgetbridge to Health Connect.
 */
internal interface HealthConnectSyncer {
    /**
     * Synchronizes data for a specific type.
     *
     * @param healthConnectClient The HealthConnectClient instance.
     * @param gbDevice The Gadgetbridge device from which data originates. The name from this
     *                 object should be used for logging purposes.
     * @param metadata The Health Connect metadata to be associated with the records.
     * @param offset The ZoneOffset for the timestamps.
     * @param sliceStartBoundary The inclusive start boundary for the data slice to be synced.
     * @param sliceEndBoundary The exclusive end boundary for the data slice to be synced.
     * @param grantedPermissions A set of granted Health Connect permissions.
     * @param db An optional DBHandler instance, used by syncers that fetch data via SampleProvider.
     *           Null if not needed by the syncer.
     * @param deviceSamples An optional list of ActivitySample, used by syncers that process
     *                      pre-fetched activity data. Null if not needed by the syncer.
     * @param context An optional Android Context, used by syncers that might need it
     *                (e.g., for resolving string resources). Null if not needed.
     * @return True if the sync was successful or if it was skipped (e.g., due to missing
     *         permissions or no data). False if an error occurred that should be
     *         considered a failure for this slice.
     */
    suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneOffset,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        db: DBHandler? = null,
        deviceSamples: List<ActivitySample>? = null,
        context: Context? = null
    ): Boolean
}