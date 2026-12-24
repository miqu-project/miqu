package com.miqu.android.thalamus.location;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Calculates approximate local sunrise and sunset times using solar zenith equations.
 */
public class SunMotion {

    private static final double OFFICIAL_ZENITH = 90.8333333333;
    private static final double DEG_TO_RAD = Math.PI / 180.0;
    private static final double RAD_TO_DEG = 180.0 / Math.PI;

    public static Calendar calculateSunrise(
            int year, int month, int day,
            double latitude, double longitude, String timeZoneId) {
        return calculateSunriseSunset(year, month, day, latitude, longitude, OFFICIAL_ZENITH, true, timeZoneId);
    }

    public static Calendar calculateSunset(
            int year, int month, int day,
            double latitude, double longitude, String timeZoneId) {
        return calculateSunriseSunset(year, month, day, latitude, longitude, OFFICIAL_ZENITH, false, timeZoneId);
    }

    private static Calendar calculateSunriseSunset(
            int year, int month, int day,
            double latitude, double longitude, double zenith, boolean isSunrise, String timeZoneId) {
        int n = dayOfYear(year, month, day);
        double lngHour = longitude / 15.0;
        double t = n + (((isSunrise ? 6.0 : 18.0) - lngHour) / 24.0);

        double m = (0.9856 * t) - 3.289;
        double l = m + (1.916 * Math.sin(m * DEG_TO_RAD))
                + (0.020 * Math.sin(2.0 * m * DEG_TO_RAD)) + 282.634;
        l = adjustToRange(l, 360.0);

        double ra = adjustToRange(RAD_TO_DEG * Math.atan(0.91764 * Math.tan(l * DEG_TO_RAD)), 360.0);
        double lQuadrant = Math.floor(l / 90.0) * 90.0;
        double raQuadrant = Math.floor(ra / 90.0) * 90.0;
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0;

        double sinDec = 0.39782 * Math.sin(l * DEG_TO_RAD);
        double cosDec = Math.cos(Math.asin(sinDec));
        double cosH = (Math.cos(zenith * DEG_TO_RAD) - (sinDec * Math.sin(latitude * DEG_TO_RAD)))
                / (cosDec * Math.cos(latitude * DEG_TO_RAD));
        if (cosH > 1 || cosH < -1) {
            return null;
        }

        double h = (isSunrise ? 360.0 - RAD_TO_DEG * Math.acos(cosH) : RAD_TO_DEG * Math.acos(cosH)) / 15.0;
        double localMeanTime = h + ra - (0.06571 * t) - 6.622;
        double ut = adjustToRange(localMeanTime - lngHour, 24.0);

        Calendar utcTime = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utcTime.set(year, month - 1, day, (int) ut, (int) ((ut - (int) ut) * 60), 0);
        utcTime.set(Calendar.SECOND, 0);

        Calendar localTime = Calendar.getInstance(TimeZone.getTimeZone(timeZoneId));
        localTime.setTimeInMillis(utcTime.getTimeInMillis());
        return localTime;
    }

    private static int dayOfYear(int year, int month, int day) {
        int[] daysInMonth = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        int doy = daysInMonth[month - 1] + day;
        if (isLeapYear(year) && month > 2) {
            doy++;
        }
        return doy;
    }

    private static boolean isLeapYear(int year) {
        return (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0);
    }

    private static double adjustToRange(double value, double max) {
        while (value < 0) {
            value += max;
        }
        while (value >= max) {
            value -= max;
        }
        return value;
    }
}
