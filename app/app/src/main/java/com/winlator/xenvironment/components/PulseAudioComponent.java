package com.winlator.xenvironment.components;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import com.winlator.contentdialog.AudioDriverConfigDialog;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.ProcessHelper;
import com.winlator.core.TarCompressorUtils;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xenvironment.EnvironmentComponent;

import java.io.File;

public class PulseAudioComponent extends EnvironmentComponent {
    private static final String GAME_NATIVE_ASSET = "pulseaudio-gamenative-20260612.tzst";
    private static final String GAME_NATIVE_MARKER = ".gamenative-20260612";
    private static final String[] LIBRARY_NAMES = {
        "libltdl.so",
        "libpulseaudio.so",
        "libpulse.so",
        "libpulsecommon-13.0.so",
        "libpulsecore-13.0.so",
        "libsndfile.so"
    };
    private static final String[] GAME_NATIVE_LIBRARY_NAMES = {
        "libgn_ltdl.so",
        "libgn_pulseaudio.so",
        "libgn_pulse.so",
        "libgn_pulsecommon-13.0.so",
        "libgn_pulsecore-13.0.so",
        "libgn_sndfile.so"
    };

    private final UnixSocketConfig socketConfig;
    private final boolean gameNative;
    private static int pid = -1;
    private float volume = AudioDriverConfigDialog.DEFAULT_VOLUME;
    private byte performanceMode = AudioDriverConfigDialog.DEFAULT_PERFORMANCE_MODE;
    private byte soundOutput = AudioDriverConfigDialog.DEFAULT_SOUND_OUTPUT;
    private static final Object lock = new Object();

    public PulseAudioComponent(UnixSocketConfig socketConfig, boolean gameNative) {
        this.socketConfig = socketConfig;
        this.gameNative = gameNative && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
        if (gameNative && !this.gameNative)
            Log.w("PulseAudio", "PulseAudio GN requires Android 9 (API 28); falling back to the standard runtime.");
    }

    @Override
    public void start() {
        synchronized (lock) {
            stop();
            pid = execPulseAudio();
        }
    }

    @Override
    public void stop() {
        synchronized (lock) {
            if (pid != -1) {
                Process.killProcess(pid);
                pid = -1;
            }
        }
    }

    public float getVolume() {
        return volume;
    }

    public void setVolume(float volume) {
        this.volume = volume;
    }

    public int getPerformanceMode() {
        return performanceMode;
    }

    public void setPerformanceMode(int performanceMode) {
        this.performanceMode = (byte)performanceMode;
    }

    public void setSoundOutput(int soundOutput) {
        this.soundOutput = (byte)soundOutput;
    }

    private int execPulseAudio() {
        Context context = environment.getContext();
        String nativeLibraryDir = context.getApplicationInfo().nativeLibraryDir;
        File workingDir = new File(context.getFilesDir(), gameNative ? "pulseaudio-gn" : "pulseaudio");

        if (gameNative) {
            if (!prepareGameNativeRuntime(context, workingDir)) return -1;
        }
        else if (!workingDir.isDirectory()) {
            workingDir.mkdirs();
            FileUtils.chmod(workingDir, 0771);
        }

        File configFile = new File(workingDir, "default.pa");
        if (gameNative) {
            FileUtils.writeString(configFile, String.join("\n",
                "load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=false socket=\""+socketConfig.path+"\"",
                "load-module module-aaudio-sink volume="+volume+" performance_mode="+performanceMode+" low_latency=true"
            ));
        }
        else {
            FileUtils.writeString(configFile, String.join("\n",
                "load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket=\""+socketConfig.path+"\"",
                "load-module module-aaudio-sink volume="+volume+" performance_mode="+performanceMode,
                "set-default-sink AAudioSink"
            ));
        }

        File modulesDir = new File(workingDir, "modules");
        EnvVars envVars = new EnvVars();
        envVars.put("LD_LIBRARY_PATH", gameNative ?
            "/system/lib64:"+modulesDir+":"+workingDir :
            "/system/lib64:"+nativeLibraryDir+":"+modulesDir);
        envVars.put("HOME", workingDir);
        envVars.put("TMPDIR", environment.getTmpDir());

        if (soundOutput != AudioDriverConfigDialog.SOUND_OUTPUT_STEREO) {
            envVars.put("LD_PRELOAD", nativeLibraryDir+"/libsoundoutputshim.so");
            envVars.put("WINLATOR_SOUND_OUTPUT", String.valueOf(soundOutput));
        }

        String command = (gameNative ? workingDir.getAbsolutePath() : nativeLibraryDir)+"/libpulseaudio.so";
        command += " --system=false";
        command += " --disable-shm=true";
        command += " --fail=false";
        command += " -n --file=default.pa";
        command += " --daemonize=false";
        command += " --use-pid-file=false";
        command += " --exit-idle-time=-1";

        return ProcessHelper.exec(command, envVars, workingDir);
    }

    private boolean prepareGameNativeRuntime(Context context, File workingDir) {
        File versionMarker = new File(workingDir, GAME_NATIVE_MARKER);
        if (!versionMarker.isFile()) {
            FileUtils.delete(workingDir);
            workingDir.mkdirs();
            FileUtils.chmod(workingDir, 0771);
            if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, GAME_NATIVE_ASSET, workingDir)) {
                Log.e("PulseAudio", "Failed to extract "+GAME_NATIVE_ASSET);
                return false;
            }
            FileUtils.writeString(versionMarker, GAME_NATIVE_ASSET);
        }

        File configDir = new File(workingDir, ".config");
        if (configDir.exists()) FileUtils.delete(configDir);

        String nativeLibraryDir = context.getApplicationInfo().nativeLibraryDir;
        for (int i = 0; i < LIBRARY_NAMES.length; i++) {
            File source = new File(nativeLibraryDir, GAME_NATIVE_LIBRARY_NAMES[i]);
            File destination = new File(workingDir, LIBRARY_NAMES[i]);
            if (!FileUtils.copy(source, destination)) {
                Log.e("PulseAudio", "Missing PulseAudio GN library: "+source.getName());
                return false;
            }
            FileUtils.chmod(destination, 0771);
        }

        return true;
    }
}
