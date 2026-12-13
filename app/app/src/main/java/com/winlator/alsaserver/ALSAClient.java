package com.winlator.alsaserver;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Process;
import android.util.Log;

import com.winlator.contentdialog.AudioDriverConfigDialog;
import com.winlator.core.KeyValueSet;
import com.winlator.math.Mathf;
import com.winlator.sysvshm.SysVSharedMemory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.locks.LockSupport;

public class ALSAClient {
    public static final boolean USE_SHARED_MEMORY = true;
    public static final byte BUFFER_OFFSET = 4;
    public enum DataType {
        U8(1), S16LE(2), S16BE(2), FLOATLE(4), FLOATBE(4);
        public final byte byteCount;

        DataType(int byteCount) {
            this.byteCount = (byte)byteCount;
        }
    }
    private DataType dataType = DataType.U8;
    private AudioTrack audioTrack = null;
    private byte channels = 2;
    private int sampleRate = 0;
    private int position;
    private int bufferSize;
    private byte frameBytes;
    private short previousUnderrunCount = 0;
    private int bufferCapacity;
    private int trackBufferFrames;
    private static final int MAX_START_LATENCY_MILLIS = 40;
    private ByteBuffer sharedBuffer;
    private ByteBuffer auxBuffer;
    private final boolean enhanced;
    private Pacer pacer = null;
    protected final Options options;
    private static short framesPerBuffer = 256;

    public static class Options {
        public short latencyMillis = AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS;
        public byte performanceMode = AudioTrack.PERFORMANCE_MODE_LOW_LATENCY;
        public float volume = AudioDriverConfigDialog.DEFAULT_VOLUME;
        public byte soundOutput = AudioDriverConfigDialog.DEFAULT_SOUND_OUTPUT;

        public static Options fromKeyValueSet(KeyValueSet config) {
            if (config == null || config.isEmpty()) return new Options();
            Options options = new Options();
            switch (config.get("performanceMode")) {
                case "0" :
                    options.performanceMode = AudioTrack.PERFORMANCE_MODE_NONE;
                    break;
                case "1" :
                    options.performanceMode = AudioTrack.PERFORMANCE_MODE_LOW_LATENCY;
                    break;
                case "2" :
                    options.performanceMode = AudioTrack.PERFORMANCE_MODE_POWER_SAVING;
                    break;
            }

            options.volume = config.getFloat("volume", AudioDriverConfigDialog.DEFAULT_VOLUME);
            options.latencyMillis = (short)config.getInt("latencyMillis", AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS);

            int soundOutput = config.getInt("soundOutput", AudioDriverConfigDialog.DEFAULT_SOUND_OUTPUT);
            if (soundOutput >= AudioDriverConfigDialog.SOUND_OUTPUT_STEREO && soundOutput <= AudioDriverConfigDialog.SOUND_OUTPUT_RIGHT)
                options.soundOutput = (byte)soundOutput;
            return options;
        }
    }

    public ALSAClient(Options options, boolean enhanced) {
        this.options = options;
        this.enhanced = enhanced;
    }

    public synchronized void release() {
        if (pacer != null) {
            pacer.release();
            pacer = null;
        }

        if (sharedBuffer != null) {
            SysVSharedMemory.unmapSHMSegment(sharedBuffer, sharedBuffer.capacity());
            sharedBuffer = null;
        }

        if (audioTrack != null) {
            audioTrack.pause();
            audioTrack.flush();
            audioTrack.release();
            audioTrack = null;
        }
    }

    public static int getPCMEncoding(DataType dataType) {
        switch (dataType) {
            case U8:
                return AudioFormat.ENCODING_PCM_8BIT;
            case S16LE:
            case S16BE:
                return AudioFormat.ENCODING_PCM_16BIT;
            case FLOATLE:
            case FLOATBE:
                return AudioFormat.ENCODING_PCM_FLOAT;
            default:
                return AudioFormat.ENCODING_DEFAULT;
        }
    }

    public static int getChannelConfig(int channels) {
        return channels <= 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
    }

    public synchronized void prepare() {
        position = 0;
        previousUnderrunCount = 0;
        frameBytes = (byte)(channels * dataType.byteCount);
        release();

        if (!isValidBufferSize()) return;

        audioTrack = createAudioTrack();
        if (audioTrack == null) {
            Log.e("ALSAClient", "Failed to create AudioTrack fmt="+dataType+" ch="+channels+" rate="+sampleRate+" frames="+bufferSize);
            return;
        }
        audioTrack.play();
        Log.d("ALSAClient", "prepare fmt="+dataType+" ch="+channels+" rate="+sampleRate+" frames="+bufferSize+
            " bytes="+getBufferSizeInBytes()+" capacityFrames="+bufferCapacity+
            " activeFrames="+audioTrack.getBufferSizeInFrames()+" enhanced="+enhanced);

        if (enhanced) {
            pacer = new Pacer(bufferSize, frameBytes, sampleRate);
            pacer.start();
        }
    }

    private AudioTrack createAudioTrack() {
        AudioFormat format = new AudioFormat.Builder()
            .setEncoding(getPCMEncoding(dataType))
            .setSampleRate(sampleRate)
            .setChannelMask(getChannelConfig(channels))
            .build();

        try {
            AudioTrack track = new AudioTrack.Builder()
                .setPerformanceMode(options.performanceMode)
                .setAudioFormat(format)
                .setBufferSizeInBytes(getBufferSizeInBytes())
                .build();

            bufferCapacity = track.getBufferCapacityInFrames();
            int startFrames = Math.max(bufferSize, sampleRate * MAX_START_LATENCY_MILLIS / 1000);
            trackBufferFrames = track.getBufferSizeInFrames();
            if (trackBufferFrames > startFrames) trackBufferFrames = track.setBufferSizeInFrames(startFrames);
            previousUnderrunCount = 0;
            if (options.volume != 1.0f) track.setVolume(options.volume);
            return track;
        }
        catch (Exception e) {
            return null;
        }
    }

    public synchronized void start() {
        if (enhanced && pacer != null) pacer.start();
        if (audioTrack != null && audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            audioTrack.play();
        }
    }

    public synchronized void stop() {
        if (enhanced && pacer != null) pacer.pause();
        if (audioTrack != null) {
            audioTrack.stop();
            audioTrack.flush();
        }
    }

    public synchronized void pause() {
        if (enhanced && pacer != null) pacer.pause();
        if (audioTrack != null) audioTrack.pause();
    }

    public synchronized void drain() {
        if (enhanced && pacer != null) pacer.flush();
        if (audioTrack != null) audioTrack.flush();
    }

    public synchronized void writeDataToTrack(ByteBuffer data) {
        if (dataType == DataType.S16LE || dataType == DataType.FLOATLE) {
            data.order(ByteOrder.LITTLE_ENDIAN);
        }
        else if (dataType == DataType.S16BE || dataType == DataType.FLOATBE) {
            data.order(ByteOrder.BIG_ENDIAN);
        }

        if (enhanced ? pacer == null : audioTrack == null) return;

        data.position(0);
        applySoundOutput(data);

        if (enhanced) {
            int bytesAccepted = pacer.write(data, data.remaining());
            if (bytesAccepted > 0) position += bytesAccepted;
            if (audioTrack != null) writeToAudioTrack(audioTrack, data);
        }
        else {
            int startPosition = data.position();
            writeToAudioTrack(audioTrack, data);
            position += data.position() - startPosition;
        }

        data.rewind();
    }

    private void writeToAudioTrack(AudioTrack track, ByteBuffer data) {
        int bytesWritten;

        do {
            try {
                bytesWritten = track.write(data, data.remaining(), AudioTrack.WRITE_BLOCKING);
                if (bytesWritten < 0) break;
                increaseBufferSizeIfUnderrunOccurs(track);
            }
            catch (Exception e) {
                break;
            }
        }
        while (data.position() != data.limit());
    }

    public void onAudioDeviceChanged() {
        if (!enhanced) return;

        AudioTrack oldTrack;
        synchronized (this) {
            if (pacer == null) return;
            oldTrack = audioTrack;
            audioTrack = null;
        }

        Log.i("ALSAClient", "Audio device changed, rebuilding output track");

        if (oldTrack != null) {
            try {
                oldTrack.pause();
                oldTrack.flush();
                oldTrack.release();
            }
            catch (Exception ignored) {}
        }

        AudioTrack newTrack = null;
        for (int i = 0; i < 5 && newTrack == null; i++) {
            newTrack = createAudioTrack();
            if (newTrack == null) {
                try {
                    Thread.sleep(200);
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        synchronized (this) {
            if (pacer == null) {
                if (newTrack != null) newTrack.release();
                return;
            }

            audioTrack = newTrack;
            if (newTrack != null) newTrack.play();
        }
    }

    private void applySoundOutput(ByteBuffer data) {
        if (channels != 2 || options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_STEREO) return;

        int frameSize = channels * dataType.byteCount;
        int frames = data.remaining() / frameSize;

        switch (dataType) {
            case U8:
                for (int i = 0; i < frames; i++) {
                    int offset = i * frameSize;
                    byte left = data.get(offset);
                    byte right = data.get(offset + 1);
                    byte value = options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_MONO ? (byte)(((left & 0xFF) + (right & 0xFF)) / 2) :
                        options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_LEFT ? left : right;
                    data.put(offset, value);
                    data.put(offset + 1, value);
                }
                break;
            case S16LE:
            case S16BE:
                for (int i = 0; i < frames; i++) {
                    int offset = i * frameBytes;
                    short left = data.getShort(offset);
                    short right = data.getShort(offset + 2);
                    short value = options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_MONO ? (short)((left + right) / 2) :
                        options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_LEFT ? left : right;
                    data.putShort(offset, value);
                    data.putShort(offset + 2, value);
                }
                break;
            case FLOATLE:
            case FLOATBE:
                for (int i = 0; i < frames; i++) {
                    int offset = i * frameBytes;
                    float left = data.getFloat(offset);
                    float right = data.getFloat(offset + 4);
                    float value = options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_MONO ? (left + right) * 0.5f :
                        options.soundOutput == AudioDriverConfigDialog.SOUND_OUTPUT_LEFT ? left : right;
                    data.putFloat(offset, value);
                    data.putFloat(offset + 4, value);
                }
                break;
        }
    }

    private void increaseBufferSizeIfUnderrunOccurs(AudioTrack track) {
        int underrunCount = track.getUnderrunCount();
        if (underrunCount > previousUnderrunCount) {
            if (trackBufferFrames < bufferCapacity) {
                int targetFrames = Math.min(trackBufferFrames + framesPerBuffer, bufferCapacity);
                Log.w("ALSAClient", "underrun count="+underrunCount+" growing "+trackBufferFrames+"->"+targetFrames+" frames (capacity="+bufferCapacity+")");
                previousUnderrunCount = (short)underrunCount;
                trackBufferFrames = track.setBufferSizeInFrames(targetFrames);
            }
            else if (underrunCount != previousUnderrunCount) {
                Log.w("ALSAClient", "underrun count="+underrunCount+" at capacity "+bufferCapacity+" frames");
                previousUnderrunCount = (short)underrunCount;
            }
        }
    }

    public int pointer() {
        if (enhanced ? pacer == null : audioTrack == null) return 0;
        return position / frameBytes;
    }

    public void setDataType(DataType dataType) {
        this.dataType = dataType;
    }

    public void setChannels(int channels) {
        this.channels = (byte)channels;
    }

    public void setSampleRate(int sampleRate) {
        this.sampleRate = sampleRate;
    }

    public void setBufferSize(int bufferSize) {
        this.bufferSize = bufferSize;
    }

    public ByteBuffer getSharedBuffer() {
        return sharedBuffer;
    }

    public void setSharedBuffer(ByteBuffer sharedBuffer) {
        if (sharedBuffer != null) {
            auxBuffer = ByteBuffer.allocateDirect(getBufferSizeInBytes()).order(ByteOrder.LITTLE_ENDIAN);
            this.sharedBuffer = sharedBuffer.order(ByteOrder.LITTLE_ENDIAN);
        }
        else {
            auxBuffer = null;
            this.sharedBuffer = null;
        }
    }

    public ByteBuffer getAuxBuffer() {
        return auxBuffer;
    }

    public DataType getDataType() {
        return dataType;
    }

    public byte getChannels() {
        return channels;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public int getBufferSize() {
        return bufferSize;
    }

    public int getBufferSizeInBytes() {
        return bufferSize * frameBytes;
    }

    public static int bufferSizeToLatencyMillis(int bufferSizeInBytes, int channels, DataType dataType, int sampleRate) {
        byte frameBytes = (byte)(channels * dataType.byteCount);
        float bufferSize = (float)bufferSizeInBytes / frameBytes;
        return (int)((bufferSize / sampleRate) * 1000);
    }

    public static int latencyMillisToBufferSize(int latencyMillis, int channels, DataType dataType, int sampleRate) {
        byte frameBytes = (byte)(channels * dataType.byteCount);
        int bufferSize = (int)Mathf.roundTo((latencyMillis * sampleRate) / 1000.0f, framesPerBuffer, false);
        return bufferSize * frameBytes;
    }

    private boolean isValidBufferSize() {
        return ((bufferSize % frameBytes) == 0) && bufferSize > 0;
    }

    public static void assignFramesPerBuffer(Context context) {
        try {
            AudioManager am = (AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            String framesPerBufferStr = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER);
            framesPerBuffer = Short.parseShort(framesPerBufferStr);
            if (framesPerBuffer == 0) framesPerBuffer = 256;
        }
        catch (Exception e) {
            framesPerBuffer = 256;
        }
    }

    private static class Pacer {
        private final ByteBuffer buffer;
        private final int capacity;
        private final int frameSize;
        private final int sampleRate;
        private int writePosition;
        private int availableBytes;
        private boolean running;
        private boolean paused;
        private boolean rebase;
        private long scheduleBaseNanos;
        private long consumedFrames;
        private Thread thread;

        Pacer(int bufferSize, int frameSize, int sampleRate) {
            this.capacity = Math.max(bufferSize * frameSize, frameSize);
            this.frameSize = frameSize;
            this.sampleRate = sampleRate;
            this.buffer = ByteBuffer.allocateDirect(capacity);
        }

        synchronized void start() {
            if (thread == null) {
                running = true;
                thread = new Thread(this::consume, "ALSAPacer");
                thread.start();
            }
            paused = false;
            rebase = true;
            notifyAll();
        }

        synchronized void pause() {
            paused = true;
            notifyAll();
        }

        synchronized void flush() {
            writePosition = 0;
            availableBytes = 0;
            notifyAll();
        }

        synchronized void release() {
            running = false;
            paused = false;
            notifyAll();

            if (thread != null) {
                thread.interrupt();
                try {
                    thread.join(500);
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                thread = null;
            }
        }

        synchronized int write(ByteBuffer data, int bytes) {
            if (!running || paused || bytes > capacity) return 0;

            while (running && !paused && capacity - availableBytes < bytes) {
                try {
                    wait();
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }

            if (!running || paused) return 0;

            ByteBuffer source = data.duplicate();
            source.position(0).limit(bytes);

            int remaining = capacity - writePosition;
            if (bytes <= remaining) {
                buffer.position(writePosition);
                buffer.put(source);
                writePosition = (writePosition + bytes) % capacity;
            }
            else {
                source.limit(remaining);
                buffer.position(writePosition);
                buffer.put(source);
                source.limit(bytes);
                buffer.position(0);
                buffer.put(source);
                writePosition = bytes - remaining;
            }

            availableBytes += bytes;
            notifyAll();
            return bytes;
        }

        private void consume() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            }
            catch (Exception ignored) {}

            int chunkBytes = Math.max(frameSize, (sampleRate / 100) * frameSize);

            while (true) {
                int bytes;

                synchronized (this) {
                    while (running && (paused || availableBytes == 0)) {
                        try {
                            wait();
                        }
                        catch (InterruptedException e) {
                            return;
                        }
                    }

                    if (!running) return;

                    if (rebase) {
                        scheduleBaseNanos = System.nanoTime();
                        consumedFrames = 0;
                        rebase = false;
                    }

                    bytes = Math.min(availableBytes, chunkBytes);
                    availableBytes -= bytes;
                    notifyAll();
                }

                // Schedule against an absolute clock: a late wakeup must not
                // slow the pacer down permanently, or it starts throttling the
                // hardware stream and causes underruns.
                consumedFrames += bytes / frameSize;
                long targetNanos = scheduleBaseNanos + (long)((double)consumedFrames / sampleRate * 1_000_000_000.0);
                long sleepNanos = targetNanos - System.nanoTime();
                if (sleepNanos > 0) LockSupport.parkNanos(sleepNanos);
            }
        }
    }
}
