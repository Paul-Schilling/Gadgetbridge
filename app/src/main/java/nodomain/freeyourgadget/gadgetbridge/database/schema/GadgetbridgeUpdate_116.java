package nodomain.freeyourgadget.gadgetbridge.database.schema;

import android.database.sqlite.SQLiteDatabase;

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.database.DBUpdateScript;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiTemperatureSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.FemometerVinca2TemperatureSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTemperatureSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiTemperatureSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.MijiaLywsdRealtimeSampleDao;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;

import java.util.Arrays;
import java.util.List;

public class GadgetbridgeUpdate_116 implements DBUpdateScript {
    private void addTemperatureColumnsIfNotExists(SQLiteDatabase database, String tableName) {
        // Add TemperatureType column if it doesn't exist
        if (!DBHelper.existsColumn(tableName, GenericTemperatureSampleDao.Properties.TemperatureType.columnName, database)) {
            database.execSQL("ALTER TABLE " + tableName + " ADD COLUMN " + GenericTemperatureSampleDao.Properties.TemperatureType.columnName + " INTEGER DEFAULT " + TemperatureSample.TYPE_UNKNOWN);
        }
        // Add TemperatureLocation column if it doesn't exist
        if (!DBHelper.existsColumn(tableName, GenericTemperatureSampleDao.Properties.TemperatureLocation.columnName, database)) {
            database.execSQL("ALTER TABLE " + tableName + " ADD COLUMN " + GenericTemperatureSampleDao.Properties.TemperatureLocation.columnName + " INTEGER DEFAULT " + TemperatureSample.LOCATION_UNKNOWN);
        }
    }

    @Override
    public void upgradeSchema(SQLiteDatabase database) {
        List<String> tableNames = Arrays.asList(
            ColmiTemperatureSampleDao.TABLENAME,
            HuaweiTemperatureSampleDao.TABLENAME,
            FemometerVinca2TemperatureSampleDao.TABLENAME,
            GenericTemperatureSampleDao.TABLENAME,
            MijiaLywsdRealtimeSampleDao.TABLENAME
        );

        for (String tableName : tableNames) {
            addTemperatureColumnsIfNotExists(database, tableName);
        }
    }

    @Override
    public void downgradeSchema(SQLiteDatabase db) {
    }
}
