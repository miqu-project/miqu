package com.miqu.android.gallery.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local SQLite cache for media GPS metadata and place cluster labels.
 * Avoids re-reading EXIF/video metadata on every open and allows custom
 * renaming of place clusters offline.
 */
public class PlacesDatabase extends SQLiteOpenHelper {

    public static final String PLACE_ALBUM_PREFIX = "place:";

    private static final String DATABASE_NAME = "places.db";
    private static final int DATABASE_VERSION = 1;

    private static final String TABLE_MEDIA_LOCATIONS = "media_locations";
    private static final String COL_MEDIA_ID = "media_id";
    private static final String COL_DATE_MODIFIED = "date_modified";
    private static final String COL_HAS_GPS = "has_gps";
    private static final String COL_LAT = "lat";
    private static final String COL_LON = "lon";
    private static final String COL_CELL_KEY = "cell_key";

    private static final String TABLE_PLACE_LABELS = "place_labels";
    private static final String COL_LABEL = "label";
    private static final String COL_IS_CUSTOM = "is_custom";

    public static class CachedLocation {
        public final long mediaId;
        public final long dateModified;
        public final boolean hasGps;
        public final double lat;
        public final double lon;
        public final String cellKey;

        public CachedLocation(long mediaId, long dateModified, boolean hasGps,
                              double lat, double lon, String cellKey) {
            this.mediaId = mediaId;
            this.dateModified = dateModified;
            this.hasGps = hasGps;
            this.lat = lat;
            this.lon = lon;
            this.cellKey = cellKey;
        }
    }

    public static class PlaceLabel {
        public final String cellKey;
        public final String label;
        public final double lat;
        public final double lon;
        public final boolean isCustom;

        public PlaceLabel(String cellKey, String label, double lat, double lon, boolean isCustom) {
            this.cellKey = cellKey;
            this.label = label;
            this.lat = lat;
            this.lon = lon;
            this.isCustom = isCustom;
        }
    }

    private static PlacesDatabase instance;

    public static synchronized PlacesDatabase getInstance(Context context) {
        if (instance == null) {
            instance = new PlacesDatabase(context.getApplicationContext());
        }
        return instance;
    }

    public static String makePlaceAlbumId(String cellKey) {
        return PLACE_ALBUM_PREFIX + cellKey;
    }

    public static boolean isPlaceAlbumId(String albumId) {
        return albumId != null && albumId.startsWith(PLACE_ALBUM_PREFIX);
    }

    public static String parseCellKey(String albumId) {
        if (!isPlaceAlbumId(albumId)) return null;
        return albumId.substring(PLACE_ALBUM_PREFIX.length());
    }

    /**
     * Buckets coordinates into ~0.05 degree grid cells (~5.5 km).
     */
    public static String makeCellKey(double lat, double lon) {
        double bucketLat = Math.round(lat * 20.0) / 20.0;
        double bucketLon = Math.round(lon * 20.0) / 20.0;
        return String.format(Locale.US, "%.2f_%.2f", bucketLat, bucketLon);
    }

    public static String formatCoordinates(double lat, double lon) {
        String latDir = lat >= 0 ? "N" : "S";
        String lonDir = lon >= 0 ? "E" : "W";
        return String.format(Locale.US, "%.2f° %s, %.2f° %s",
                Math.abs(lat), latDir, Math.abs(lon), lonDir);
    }

    private PlacesDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_MEDIA_LOCATIONS + " (" +
                COL_MEDIA_ID + " INTEGER PRIMARY KEY, " +
                COL_DATE_MODIFIED + " INTEGER NOT NULL, " +
                COL_HAS_GPS + " INTEGER NOT NULL, " +
                COL_LAT + " REAL, " +
                COL_LON + " REAL, " +
                COL_CELL_KEY + " TEXT)");

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_locations_cell " +
                "ON " + TABLE_MEDIA_LOCATIONS + " (" + COL_CELL_KEY + ")");

        db.execSQL("CREATE TABLE " + TABLE_PLACE_LABELS + " (" +
                COL_CELL_KEY + " TEXT PRIMARY KEY, " +
                COL_LABEL + " TEXT NOT NULL, " +
                COL_LAT + " REAL NOT NULL, " +
                COL_LON + " REAL NOT NULL, " +
                COL_IS_CUSTOM + " INTEGER NOT NULL DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_MEDIA_LOCATIONS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_PLACE_LABELS);
        onCreate(db);
    }

    public Map<Long, CachedLocation> getAllCachedLocations() {
        Map<Long, CachedLocation> map = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String[] cols = {COL_MEDIA_ID, COL_DATE_MODIFIED, COL_HAS_GPS, COL_LAT, COL_LON, COL_CELL_KEY};
        try (Cursor c = db.query(TABLE_MEDIA_LOCATIONS, cols, null, null, null, null, null)) {
            while (c.moveToNext()) {
                long mediaId = c.getLong(0);
                long dateModified = c.getLong(1);
                boolean hasGps = c.getInt(2) == 1;
                double lat = c.isNull(3) ? 0 : c.getDouble(3);
                double lon = c.isNull(4) ? 0 : c.getDouble(4);
                String cellKey = c.getString(5);
                map.put(mediaId, new CachedLocation(mediaId, dateModified, hasGps, lat, lon, cellKey));
            }
        }
        return map;
    }

    public void upsertLocations(List<CachedLocation> locations) {
        if (locations == null || locations.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (CachedLocation loc : locations) {
                ContentValues values = new ContentValues();
                values.put(COL_MEDIA_ID, loc.mediaId);
                values.put(COL_DATE_MODIFIED, loc.dateModified);
                values.put(COL_HAS_GPS, loc.hasGps ? 1 : 0);
                if (loc.hasGps) {
                    values.put(COL_LAT, loc.lat);
                    values.put(COL_LON, loc.lon);
                    values.put(COL_CELL_KEY, loc.cellKey);
                } else {
                    values.putNull(COL_LAT);
                    values.putNull(COL_LON);
                    values.putNull(COL_CELL_KEY);
                }
                db.insertWithOnConflict(TABLE_MEDIA_LOCATIONS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public Map<String, PlaceLabel> getAllLabels() {
        Map<String, PlaceLabel> map = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String[] cols = {COL_CELL_KEY, COL_LABEL, COL_LAT, COL_LON, COL_IS_CUSTOM};
        try (Cursor c = db.query(TABLE_PLACE_LABELS, cols, null, null, null, null, null)) {
            while (c.moveToNext()) {
                String cellKey = c.getString(0);
                String label = c.getString(1);
                double lat = c.getDouble(2);
                double lon = c.getDouble(3);
                boolean isCustom = c.getInt(4) == 1;
                map.put(cellKey, new PlaceLabel(cellKey, label, lat, lon, isCustom));
            }
        }
        return map;
    }

    public void upsertLabel(String cellKey, String label, double lat, double lon, boolean isCustom) {
        if (cellKey == null || label == null || label.trim().isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_CELL_KEY, cellKey);
        values.put(COL_LABEL, label.trim());
        values.put(COL_LAT, lat);
        values.put(COL_LON, lon);
        values.put(COL_IS_CUSTOM, isCustom ? 1 : 0);
        db.insertWithOnConflict(TABLE_PLACE_LABELS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public List<Long> getMediaIdsForCell(String cellKey) {
        List<Long> ids = new ArrayList<>();
        if (cellKey == null) return ids;
        SQLiteDatabase db = getReadableDatabase();
        String[] cols = {COL_MEDIA_ID};
        try (Cursor c = db.query(TABLE_MEDIA_LOCATIONS, cols,
                COL_CELL_KEY + "=? AND " + COL_HAS_GPS + "=1",
                new String[]{cellKey}, null, null, COL_DATE_MODIFIED + " DESC")) {
            while (c.moveToNext()) {
                ids.add(c.getLong(0));
            }
        }
        return ids;
    }
}
