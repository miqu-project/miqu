package com.miqu.android.thalamus.main;
import java.util.Calendar;
import java.util.TimeZone;

public class SunMotion {

    private static final double DEG_TO_RAD = Math.PI / 180.0;
    private static final double RAD_TO_DEG = 180.0 / Math.PI;

    // Calculate the sunrise time for the given date, location, and timezone
    public static Calendar calculateSunrise(int year, int month, int day,
                                            double latitude, double longitude, String timeZoneId) {
        double zenith = 90.8333333333; // Official sunrise definition
        return calculateSunriseSunset(year, month, day, latitude, longitude, zenith, true, timeZoneId);
    }

    // Calculate the sunset time for the given date, location, and timezone
    public static Calendar calculateSunset(int year, int month, int day,
                                           double latitude, double longitude, String timeZoneId) {
        double zenith = 90.8333333333; // Official sunset definition
        return calculateSunriseSunset(year, month, day, latitude, longitude, zenith, false, timeZoneId);
    }

    // Calculate sunrise or sunset time based on the given zenith angle
    private static Calendar calculateSunriseSunset(int year, int month, int day,
                                                   double latitude, double longitude, double zenith, boolean isSunrise, String timeZoneId) {
        // 1. Calculate the day of the year
        int n = dayOfYear(year, month, day);

        // 2. Convert the longitude to hour value and calculate an approximate time
        double lngHour = longitude / 15.0;
        double t;
        if (isSunrise) {
            t = n + ((6.0 - lngHour) / 24.0);  // Sunrise
        } else {
            t = n + ((18.0 - lngHour) / 24.0); // Sunset
        }

        // 3. Calculate the Sun's mean anomaly
        double M = (0.9856 * t) - 3.289;

        // 4. Calculate the Sun's true longitude
        double L = M + (1.916 * Math.sin(M * DEG_TO_RAD)) + (0.020 * Math.sin(2.0 * M * DEG_TO_RAD)) + 282.634;
        L = adjustToRange(L, 360.0);

        // 5a. Calculate the Sun's right ascension
        double RA = RAD_TO_DEG * Math.atan(0.91764 * Math.tan(L * DEG_TO_RAD));
        RA = adjustToRange(RA, 360.0);

        // 5b. Right ascension value needs to be in the same quadrant as L
        double Lquadrant = (Math.floor(L / 90.0)) * 90.0;
        double RAquadrant = (Math.floor(RA / 90.0)) * 90.0;
        RA = RA + (Lquadrant - RAquadrant);

        // 5c. Right ascension value needs to be converted into hours
        RA = RA / 15.0;

        // 6. Calculate the Sun's declination
        double sinDec = 0.39782 * Math.sin(L * DEG_TO_RAD);
        double cosDec = Math.cos(Math.asin(sinDec));

        // 7a. Calculate the Sun's local hour angle
        double cosH = (Math.cos(zenith * DEG_TO_RAD) - (sinDec * Math.sin(latitude * DEG_TO_RAD))) /
                (cosDec * Math.cos(latitude * DEG_TO_RAD));

        if (cosH > 1 || cosH < -1) {
            // No sunrise or sunset on this day at this location (e.g., near the poles)
            return null;
        }

        // 7b. Finish calculating H and convert into hours
        double H;
        if (isSunrise) {
            H = 360.0 - RAD_TO_DEG * Math.acos(cosH); // Sunrise
        } else {
            H = RAD_TO_DEG * Math.acos(cosH);         // Sunset
        }
        H = H / 15.0;

        // 8. Calculate local mean time of rising/setting
        double T = H + RA - (0.06571 * t) - 6.622;

        // 9. Adjust back to UTC (UT)
        double UT = T - lngHour;
        UT = adjustToRange(UT, 24.0);

        // 10. Convert UTC time to the specified local time zone
        Calendar utcTime = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utcTime.set(year, month - 1, day, (int) UT, (int) ((UT - (int) UT) * 60), 0);
        utcTime.set(Calendar.SECOND, 0);

        // Adjust the time to the specified timezone
        Calendar localTime = Calendar.getInstance(TimeZone.getTimeZone(timeZoneId));
        localTime.setTimeInMillis(utcTime.getTimeInMillis());

        return localTime;
    }

    // Calculate the day of the year (1 to 366)
    private static int dayOfYear(int year, int month, int day) {
        int[] daysInMonth = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        int doy = daysInMonth[month - 1] + day;
        if (isLeapYear(year) && month > 2) {
            doy++;
        }
        return doy;
    }

    // Check if the given year is a leap year
    private static boolean isLeapYear(int year) {
        return (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0);
    }

    // Adjust a value to be within a specific range (e.g., 0 to max)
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
