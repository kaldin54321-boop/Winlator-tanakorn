package com.winlator.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.LocaleList;

import androidx.preference.PreferenceManager;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class CountryUtils {
    public static final String PREF_COUNTRY = "radio_country";

    public static class Country {
        public final String code;
        public final String name;

        Country(String code, String name) {
            this.code = code;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private CountryUtils() {}

    // Building the display-name list walks every ISO country with a
    // localized lookup; cache it per display locale (callers read-only).
    private static List<Country> cachedCountries;
    private static String cachedCountriesLocale;

    public static List<Country> getCountries() {
        Locale displayLocale = Locale.getDefault();
        String localeTag = displayLocale.toLanguageTag();
        synchronized (CountryUtils.class) {
            if (cachedCountries != null && localeTag.equals(cachedCountriesLocale)) {
                return cachedCountries;
            }
            Collator collator = Collator.getInstance(displayLocale);
            ArrayList<Country> countries = new ArrayList<>();
            for (String code : Locale.getISOCountries()) {
                String name = new Locale("", code).getDisplayCountry(displayLocale);
                if (name.isEmpty() || name.equalsIgnoreCase(code)) continue;
                countries.add(new Country(code, name));
            }
            Collections.sort(countries, (a, b) -> collator.compare(a.name, b.name));
            cachedCountries = countries;
            cachedCountriesLocale = localeTag;
            return countries;
        }
    }

    public static String getCountryName(String code) {
        if (code == null || code.length() != 2) return "";
        String upper = code.toUpperCase(Locale.ROOT);
        String name = new Locale("", upper).getDisplayCountry(Locale.getDefault());
        return name.isEmpty() ? upper : name;
    }

    public static String getSelectedCountry(Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        String code = preferences.getString(PREF_COUNTRY, null);
        if (code == null || code.length() != 2) code = getDeviceCountryCode();
        if (code == null || code.length() != 2) code = Locale.getDefault().getCountry();
        if (code == null || code.length() != 2) code = "US";
        return code.toUpperCase(Locale.ROOT);
    }

    /**
     * Country configured in the device's system language/region settings.
     * Resources.getSystem() is used because the app's own locale override
     * (LocaleHelper) can carry a language without a region, which would
     * otherwise fall back to the built-in US default.
     */
    public static String getDeviceCountryCode() {
        LocaleList locales = Resources.getSystem().getConfiguration().getLocales();
        for (int i = 0; i < locales.size(); i++) {
            String country = locales.get(i).getCountry();
            if (country == null) continue;
            country = country.trim();
            if (country.length() == 2 && !country.equalsIgnoreCase("ZZ")) {
                return country.toUpperCase(Locale.ROOT);
            }
        }
        return "";
    }

    public static void setSelectedCountry(Context context, String code) {
        if (code == null || code.length() != 2) return;
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(PREF_COUNTRY, code.toUpperCase(Locale.ROOT)).apply();
    }
}
