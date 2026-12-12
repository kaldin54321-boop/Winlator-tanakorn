package com.winlator.renderer;

import android.opengl.GLES20;
import android.os.SystemClock;
import android.util.Log;

import com.winlator.renderer.effects.Effect;
import com.winlator.renderer.effects.FrameGenerationEffect;
import com.winlator.renderer.material.ScreenMaterial;

import java.util.ArrayList;

public class EffectComposer {
    private static final String TAG = "EffectComposer";
    private boolean isRendering = false;

    private final GLRenderer renderer;
    private RenderTarget readBuffer = null;
    private RenderTarget writeBuffer = null;
    private final ArrayList<Effect> effects = new ArrayList<>();
    private FrameGenerationEffect frameGenerationEffect;

    public static final boolean logEnabled = false;

    private long lastTime = 0;
    private int frameCount = 0;
    private long lastFPS = 0;

    private void LogString(String message) {
        if (logEnabled) Log.d(TAG, message);
    }

    public EffectComposer(GLRenderer renderer) {
        this.renderer = renderer;
    }

    private void initBuffers() {
        if (readBuffer == null) {
            readBuffer = new RenderTarget();
            readBuffer.allocateFramebuffer(renderer.surfaceWidth, renderer.surfaceHeight);
        }

        if (writeBuffer == null) {
            writeBuffer = new RenderTarget();
            writeBuffer.allocateFramebuffer(renderer.surfaceWidth, renderer.surfaceHeight);
        }
    }

    public synchronized void addEffect(Effect effect) {
        if ((frameGenerationEffect != null) && !(effect instanceof FrameGenerationEffect))
            return;
        if (!effects.contains(effect)) {
            effects.add(effect);
            if (effect instanceof FrameGenerationEffect) {
                frameGenerationEffect = (FrameGenerationEffect) effect;
                Log.d(TAG, "FrameGenerationEffect added");
            }
        }
        renderer.xServerView.requestRender();
    }

    public synchronized <T extends Effect> T getEffect(Class<T> effectClass) {
        for (Effect effect : effects) {
            if (effect.getClass() == effectClass) return effectClass.cast(effect);
        }
        return null;
    }

    public synchronized boolean hasEffects() {
        return !effects.isEmpty();
    }

    public synchronized void removeEffect(Effect effect) {
        if (effects.remove(effect) && effect == frameGenerationEffect) {
            frameGenerationEffect = null;
            // GL/native resources must be released on the render thread.
            renderer.xServerView.queueEvent(((FrameGenerationEffect) effect)::cleanup);
        }
        renderer.xServerView.requestRender();
    }

    private void swapBuffers() {
        RenderTarget tmp = writeBuffer;
        writeBuffer = readBuffer;
        readBuffer = tmp;
    }

    private int determineFrameSequence() {
        if (frameGenerationEffect != null && frameGenerationEffect.isEnabled()) {
            int frameType = frameGenerationEffect.getFrameToDisplay();

            if (frameType == 1 && !frameGenerationEffect.isReadyForGeneration()) {
                LogString("Generation not ready yet, showing real frame instead");
                return 0;
            }

            return frameType;
        }
        return 0;
    }

    private void renderEffect(Effect effect) {
        ScreenMaterial material = effect.getMaterial();
        if (material == null) return;

        material.use();

        if (!(effect instanceof FrameGenerationEffect)) {
            material.setUniformVec2(material.uniforms.resolution, renderer.surfaceWidth, renderer.surfaceHeight);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, readBuffer.getTextureId());
            material.setUniformInt(material.uniforms.screenTexture, 0);
        }

        renderer.getQuadVertices().bind(material.programId);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, renderer.getQuadVertices().count());
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    public synchronized void render() {
        if (isRendering) return;

        isRendering = true;

        try {
            initBuffers();

            int currentSequence = determineFrameSequence();

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, hasEffects() ? readBuffer.getFramebuffer() : 0);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

            renderer.drawFrame();

            for (int i = 0; i < effects.size(); i++) {
                Effect effect = effects.get(i);
                boolean renderToScreen = (i == effects.size() - 1);
                int targetFramebuffer = renderToScreen ? 0 : writeBuffer.getFramebuffer();

                if (effect == frameGenerationEffect) {
                    // FrameGenerationEffect samples its own prev/curr capture textures,
                    // so the scene has to stay in readBuffer while prepareFrame() captures it.
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, readBuffer.getFramebuffer());
                    GLES20.glViewport(0, 0, renderer.surfaceWidth, renderer.surfaceHeight);
                    renderer.setViewportNeedsUpdate(true);

                    frameGenerationEffect.prepareFrame(renderer.surfaceWidth, renderer.surfaceHeight, currentSequence);

                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFramebuffer);
                    GLES20.glViewport(0, 0, renderer.surfaceWidth, renderer.surfaceHeight);
                    renderer.setViewportNeedsUpdate(true);

                    effect.getMaterial().use();
                    frameGenerationEffect.setupShaderUniforms();

                    renderEffect(effect);

                    if (!renderToScreen) swapBuffers();
                }
                else {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFramebuffer);
                    GLES20.glViewport(0, 0, renderer.surfaceWidth, renderer.surfaceHeight);
                    renderer.setViewportNeedsUpdate(true);
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

                    renderEffect(effect);
                    swapBuffers();
                }
            }

            // Multiplied pacing needs consecutive frames; keep the render loop alive
            // while generation is on.
            if (frameGenerationEffect != null && frameGenerationEffect.isEnabled()) {
                renderer.xServerView.requestRender();
            }
        }
        finally {
            isRendering = false;
        }
    }

    public synchronized void configureFrameGeneration(int initialFPS, int mode) {
        if (frameGenerationEffect != null) {
            frameGenerationEffect.setInitialFPS(initialFPS);
            frameGenerationEffect.setGenerationMode(mode);
        }
        renderer.xServerView.requestRender();
    }

    public void setDisplayRefreshRate(int refreshRate) {
        if (frameGenerationEffect != null) frameGenerationEffect.setDisplayRefreshRate(refreshRate);
    }

    public void setFrameGenerationVariables(int generationMode, int fpsMultiplier, int apiMode,
                                            boolean usePostProcessing, boolean blendModeAuto, float blendScale) {
        if (frameGenerationEffect != null && frameGenerationEffect.isEnabled()) {
            Log.d(TAG, "FrameGenerationEffect restart");
            int initialFPS = frameGenerationEffect.isAutoDetectFPS() ? 0 : frameGenerationEffect.getInitialFPS();

            frameGenerationEffect.toggleGeneration();
            removeEffect(frameGenerationEffect);

            frameGenerationEffect = new FrameGenerationEffect(renderer, generationMode, fpsMultiplier, apiMode,
                usePostProcessing, blendModeAuto, blendScale);
            addEffect(frameGenerationEffect);
            frameGenerationEffect.toggleGeneration();
            frameGenerationEffect.setInitialFPS(initialFPS);
        }
    }

    public synchronized void updateFPS() {
        if (lastTime == 0) lastTime = SystemClock.elapsedRealtime();
        long time = SystemClock.elapsedRealtime();
        if (time >= lastTime + 500) {
            lastFPS = (frameCount * 1000L) / (time - lastTime);
            lastTime = time;
            frameCount = 0;
            if (frameGenerationEffect != null && frameGenerationEffect.isEnabled() && frameGenerationEffect.isAutoDetectFPS()) {
                frameGenerationEffect.updateFPS((int) lastFPS);
            }
        }
        frameCount++;
    }

    public synchronized FrameGenerationSettings getFrameGenerationSettings() {
        if (frameGenerationEffect != null) {
            return new FrameGenerationSettings(
                frameGenerationEffect.getInitialFPS(),
                frameGenerationEffect.isAutoDetectFPS(),
                frameGenerationEffect.getCurrentRealFrameInterval(),
                frameGenerationEffect.getCurrentTargetFrameInterval(),
                frameGenerationEffect.getFpsMultiplier());
        }
        return null;
    }

    public static class FrameGenerationSettings {
        public final int initialFPS;
        public final boolean autoDetect;
        public final long realInterval;
        public final long targetInterval;
        public final int fpsMultiplier;

        public FrameGenerationSettings(int initialFPS, boolean autoDetect, long realInterval,
                                       long targetInterval, int fpsMultiplier) {
            this.initialFPS = initialFPS;
            this.autoDetect = autoDetect;
            this.realInterval = realInterval;
            this.targetInterval = targetInterval;
            this.fpsMultiplier = fpsMultiplier;
        }
    }
}
