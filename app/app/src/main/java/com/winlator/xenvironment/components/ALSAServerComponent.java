package com.winlator.xenvironment.components;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import com.winlator.alsaserver.ALSAClient;
import com.winlator.alsaserver.ALSAClientConnectionHandler;
import com.winlator.alsaserver.ALSARequestHandler;
import com.winlator.xconnector.ConnectedClient;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xconnector.XConnectorEpoll;
import com.winlator.xenvironment.EnvironmentComponent;

public class ALSAServerComponent extends EnvironmentComponent {
    private XConnectorEpoll connector;
    private final UnixSocketConfig socketConfig;
    private final ALSAClient.Options options;
    private final boolean enhanced;
    private AudioManager audioManager;
    private AudioDeviceCallback audioDeviceCallback;

    public ALSAServerComponent(UnixSocketConfig socketConfig, ALSAClient.Options options, boolean enhanced) {
        this.socketConfig = socketConfig;
        this.options = options;
        this.enhanced = enhanced;
    }

    @Override
    public void start() {
        if (connector != null) return;
        ALSAClient.assignFramesPerBuffer(environment.getContext());
        connector = new XConnectorEpoll(socketConfig, new ALSAClientConnectionHandler(options, enhanced), new ALSARequestHandler());
        connector.setMultithreadedClients(true);
        connector.start();

        if (enhanced) {
            audioManager = (AudioManager)environment.getContext().getSystemService(Context.AUDIO_SERVICE);
            audioDeviceCallback = new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                    notifyAudioDeviceChanged();
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                    notifyAudioDeviceChanged();
                }
            };
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, new Handler(Looper.getMainLooper()));
        }
    }

    @Override
    public void stop() {
        if (audioManager != null && audioDeviceCallback != null) {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback);
            audioDeviceCallback = null;
            audioManager = null;
        }

        if (connector != null) {
            connector.destroy();
            connector = null;
        }
    }

    @Override
    public void onResume() {
        if (enhanced) notifyAudioDeviceChanged();
    }

    public void notifyAudioDeviceChanged() {
        if (connector == null) return;

        for (ConnectedClient client : connector.getClientsCopy()) {
            Object tag = client.getTag();
            if (tag instanceof ALSAClient) ((ALSAClient)tag).onAudioDeviceChanged();
        }
    }
}
