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
    along with this program.  If not, see <https://www.gnu.org/licenses/>. 
*/
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.health.connect.client.HealthConnectClient;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HealthConnectSyncWorker extends Worker {
    private static final Logger LOG = LoggerFactory.getLogger(HealthConnectSyncWorker.class);

    public HealthConnectSyncWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        LOG.info("Health Connect sync worker started");
        try {
            HealthConnectClient healthConnectClient = HealthConnectUtils.healthConnectInit(getApplicationContext());
            if (healthConnectClient != null) {
                new HealthConnectUtils(null).healthConnectDataSync(getApplicationContext(), healthConnectClient, null);
            }
            return Result.success();
        } catch (Exception e) {
            LOG.error("Health Connect sync worker failed", e);
            return Result.failure();
        }
    }
}