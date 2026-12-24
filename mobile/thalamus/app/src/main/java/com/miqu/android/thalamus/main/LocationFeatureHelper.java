package com.miqu.android.thalamus.main;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Resolves coordinates and time zone for location-dependent features (such as
 * sunrise/sunset calculation) without any hardcoded location fallback.
 */
public final class LocationFeatureHelper {

    public static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    public static final String KEY_USE_GPS_LOCATION = "use_gps_location";
    public static final String KEY_MANUAL_LATITUDE = "manual_latitude";
    public static final String KEY_MANUAL_LONGITUDE = "manual_longitude";
    public static final String KEY_MANUAL_TIMEZONE = "manual_timezone";

    private LocationFeatureHelper() {
    }

    public static final class ResolvedLocation {
        public final double latitude;
        public final double longitude;
        public final String source;

        public ResolvedLocation(double latitude, double longitude, @NonNull String source) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.source = source;
        }
    }

    public static boolean hasLocationPermission(@NonNull Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Resolves coordinates from GPS (if enabled and permitted) or manual latitude/longitude.
     * Returns null when neither is available; there is intentionally no hardcoded fallback.
     */
    @Nullable
    public static ResolvedLocation resolveLocation(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        boolean useGps = prefs.getBoolean(KEY_USE_GPS_LOCATION, false);

        if (useGps && hasLocationPermission(context)) {
            Location gps = getBestLastKnownLocation(context);
            if (gps != null) {
                return new ResolvedLocation(gps.getLatitude(), gps.getLongitude(), "GPS");
            }
        }

        Double lat = parseDoubleOrNull(prefs.getString(KEY_MANUAL_LATITUDE, null));
        Double lon = parseDoubleOrNull(prefs.getString(KEY_MANUAL_LONGITUDE, null));
        if (lat != null && lon != null && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0) {
            return new ResolvedLocation(lat, lon, "Manual");
        }

        return null;
    }

    /**
     * Returns the user-configured time zone ID if valid, or falls back to the device time zone.
     */
    @NonNull
    public static String resolveTimeZoneId(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        String custom = prefs.getString(KEY_MANUAL_TIMEZONE, null);
        if (custom != null) {
            String trimmed = custom.trim();
            if (!trimmed.isEmpty() && isValidTimeZoneId(trimmed)) {
                return TimeZone.getTimeZone(trimmed).getID();
            }
        }
        return TimeZone.getDefault().getID();
    }

    public static boolean isCustomTimeZoneActive(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        String custom = prefs.getString(KEY_MANUAL_TIMEZONE, null);
        return custom != null && !custom.trim().isEmpty() && isValidTimeZoneId(custom.trim());
    }

    public static boolean isValidTimeZoneId(@Nullable String id) {
        if (id == null) {
            return false;
        }
        String trimmed = id.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if ("GMT".equalsIgnoreCase(trimmed) || "UTC".equalsIgnoreCase(trimmed)) {
            return true;
        }
        for (String available : TimeZone.getAvailableIDs()) {
            if (available.equals(trimmed)) {
                return true;
            }
        }
        return trimmed.startsWith("GMT+") || trimmed.startsWith("GMT-");
    }

    @Nullable
    public static Double parseDoubleOrNull(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            double value = Double.parseDouble(trimmed);
            return Double.isNaN(value) || Double.isInfinite(value) ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Nullable
    public static String formatSunTimesPreview(@NonNull ResolvedLocation loc, @NonNull String timeZoneId) {
        Calendar today = Calendar.getInstance(TimeZone.getTimeZone(timeZoneId));
        int day = today.get(Calendar.DAY_OF_MONTH);
        int month = today.get(Calendar.MONTH) + 1;
        int year = today.get(Calendar.YEAR);
        Calendar sunrise = SunMotion.calculateSunrise(year, month, day, loc.latitude, loc.longitude, timeZoneId);
        Calendar sunset = SunMotion.calculateSunset(year, month, day, loc.latitude, loc.longitude, timeZoneId);
        if (sunrise == null || sunset == null) {
            return null;
        }
        SimpleDateFormat timeFormat = new SimpleDateFormat("hh:mm a", Locale.getDefault());
        timeFormat.setTimeZone(TimeZone.getTimeZone(timeZoneId));
        return "Sunrise " + timeFormat.format(sunrise.getTime())
                + " • Sunset " + timeFormat.format(sunset.getTime());
    }

    /**
     * Formats today's sunrise and/or sunset for the configured location, or returns null
     * if neither GPS nor manual coordinates are available.
     */
    @Nullable
    public static String formatSunQueryResponse(@NonNull Context context, boolean wantSunrise, boolean wantSunset) {
        ResolvedLocation loc = resolveLocation(context);
        if (loc == null) {
            return null;
        }
        String timeZoneId = resolveTimeZoneId(context);
        TimeZone tz = TimeZone.getTimeZone(timeZoneId);
        Calendar today = Calendar.getInstance(tz);
        int day = today.get(Calendar.DAY_OF_MONTH);
        int month = today.get(Calendar.MONTH) + 1;
        int year = today.get(Calendar.YEAR);
        SimpleDateFormat timeFormat = new SimpleDateFormat("hh:mm a", Locale.getDefault());
        timeFormat.setTimeZone(tz);

        if (wantSunrise && wantSunset) {
            Calendar sunrise = SunMotion.calculateSunrise(year, month, day, loc.latitude, loc.longitude, timeZoneId);
            Calendar sunset = SunMotion.calculateSunset(year, month, day, loc.latitude, loc.longitude, timeZoneId);
            String sr = sunrise != null ? timeFormat.format(sunrise.getTime()) : "unavailable";
            String ss = sunset != null ? timeFormat.format(sunset.getTime()) : "unavailable";
            return "Sunrise is at " + sr + " and sunset is at " + ss + ".";
        } else if (wantSunrise) {
            Calendar sunrise = SunMotion.calculateSunrise(year, month, day, loc.latitude, loc.longitude, timeZoneId);
            return sunrise != null
                    ? "Sunrises at " + timeFormat.format(sunrise.getTime())
                    : "No sunrise today at this location";
        } else {
            Calendar sunset = SunMotion.calculateSunset(year, month, day, loc.latitude, loc.longitude, timeZoneId);
            return sunset != null
                    ? "Sun sets at " + timeFormat.format(sunset.getTime())
                    : "No sunset today at this location";
        }
    }

    @SuppressLint("MissingPermission")
    @Nullable
    private static Location getBestLastKnownLocation(@NonNull Context context) {
        LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            return null;
        }
        List<String> providers = lm.getProviders(true);
        Location best = null;
        for (String provider : providers) {
            try {
                Location candidate = lm.getLastKnownLocation(provider);
                if (candidate == null) {
                    continue;
                }
                if (best == null || candidate.getTime() > best.getTime()) {
                    best = candidate;
                }
            } catch (SecurityException ignored) {
                // Permission revoked mid-call
            }
        }
        return best;
    }
}
