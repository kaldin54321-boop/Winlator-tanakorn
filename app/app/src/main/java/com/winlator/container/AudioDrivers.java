package com.winlator.container;

public abstract class AudioDrivers {
    public static final String ALSA = "alsa";
    public static final String ALSA_ENHANCED = "alsa-enhanced";
    public static final String PULSEAUDIO = "pulseaudio";
    public static final String PULSEAUDIO_GN = "pulseaudio-gn";

    public static boolean isAlsa(String audioDriver) {
        return audioDriver != null && (audioDriver.equals(ALSA) || audioDriver.equals(ALSA_ENHANCED));
    }

    public static boolean isPulseAudio(String audioDriver) {
        return audioDriver != null && (audioDriver.equals(PULSEAUDIO) || audioDriver.equals(PULSEAUDIO_GN));
    }
}
