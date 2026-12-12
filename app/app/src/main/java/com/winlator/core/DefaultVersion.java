package com.winlator.core;

import android.content.Context;

import com.winlator.container.GraphicsDrivers;

import java.util.Locale;

public abstract class DefaultVersion {
    public static final String BOX64 = "0.4.4";
    public static final String TURNIP = "26.3.0";
    public static final String VORTEK = "2.1";
    public static final String ZINK = "22.2.5";
    // Mesa 24.0.9 guest built against the frozen classic vtest host:
    // needs the classic wire patch (workflow patch + patch-24-final/fix2/
    // fix3), a STATIC glapi (shared libglapi.so.0 from the 23.1.9-era
    // rootfs crashes _mesa_init_remap_table), and a guest-side default
    // for max_shader_sampler_views (it sits past the host's caps_v2
    // prefix and would otherwise be 0, failing every sampler shader).
    // 25.x still corrupts the cube through this host; do not ship it.
    // Must always name a file present under
    // app/src/main/assets/graphics_driver/.
    public static final String VIRGL = "24.0.9";
    public static final String GLADIO = "1.1";
    // Pinned to 25.0.0 (Mesa 25 + LLVM 15, contemporaneous pairing): the
    // in-house Mesa 26.0.0 + LLVM 22 build rendered clear-color/black only
    // (no geometry, zero errors) on both the GL and Vulkan slots, while its
    // server protocol and env were verified byte-identical to the working
    // reference -- i.e. the 26.0.0 binaries' shared llvmpipe rasterizer is
    // suspect (possibly misbuilt under QEMU user-mode CI). 25.0.0 is the
    // proven correctly-paired fallback. Revisit only with a natively-built
    // and on-device-verified Mesa 26+ asset; keep build-llvmpipe-winlator.yml
    // defaults in sync with this pin.
    public static final String LLVMPIPE = "25.0.0";
    public static final String D7VK = "1.11";
    public static final String DGVOODOO = "1.0";
    public static final String D8VK = "1.0";
    public static final String VKD3D = "2.14.1";
    public static final String WINED3D = WineInfo.MAIN_WINE_VERSION;
    public static final String CNC_DDRAW = "6.6";
    public static final String SOUNDFONT = "SONiVOX-EAS-GM-Wavetable";
    public static final String MINOR_DXVK = "1.10.3";
    public static final String MAJOR_DXVK = "2.4.1";
    /** DXVK 2.6.2 with the PanVK partial-PS-input workaround (correct colors). */
    public static final String PANVK_WRAPPER_DXVK = "2.6.2.1";
    public static final String VEGAS = "2.7.3";
    /** Latest isygold/panDXVK release packaged as pandxvk-v01.tzst. */
    public static final String PANDXVK = "v01";

    public static String VEGAS() {
        return VEGAS;
    }

    public static String PANDXVK() {
        return PANDXVK;
    }

    public static String DXVK() {
        return DXVK(null);
    }

    public static String DXVK(String vulkanDriver) {
        int vkApiVersion = 0;
        if (vulkanDriver != null && vulkanDriver.equals(GraphicsDrivers.VORTEK)) vkApiVersion = GPUHelper.vkGetApiVersion();
        // lavapipe (llvmpipe Vulkan) exposes Vulkan 1.4, same as Turnip -> always MAJOR_DXVK.
        // Vortek keeps the GPU-dependent check since its vk version comes from the host GPU.
        // PanVK (FristOneRR kbase driver through the PanVK renderer) exposes Vulkan 1.3+
        // on supported Mali -> always MAJOR_DXVK.
        return vulkanDriver == null || vulkanDriver.equals(GraphicsDrivers.TURNIP) || vulkanDriver.equals(GraphicsDrivers.PANVK) || vulkanDriver.equals(GraphicsDrivers.LLVMPIPE) || vkApiVersion >= GPUHelper.vkMakeVersion(1, 3, 0) ? MAJOR_DXVK : MINOR_DXVK;
    }

    /**
     * Context-aware variant: if PanVK is selected but no installed PanVK
     * package can actually be dlopen'd, the session falls back to the system
     * Mali driver (Vulkan 1.1) and DXVK 2.x cannot start -- use the 1.x line,
     * exactly like Vortek on the same GPU.
     */
    public static String DXVK(Context context, String vulkanDriver) {
        if (context != null && GraphicsDrivers.PANVK.equals(vulkanDriver) && !PanvkDriver.hasLoadableDriver(context)) {
            return MINOR_DXVK;
        }
        return DXVK(vulkanDriver);
    }

    public static String valueOf(String name) {
        switch (name.toUpperCase(Locale.ENGLISH)) {
            case "BOX64": return BOX64;
            case "TURNIP": return TURNIP;
            case "VORTEK": return VORTEK;
            // PanVK reuses the Vortek guest ICD.
            case "PANVK": return VORTEK;
            case "ZINK": return ZINK;
            case "VIRGL": return VIRGL;
            case "GLADIO": return GLADIO;
            case "LLVMPIPE": return LLVMPIPE;
            case "D7VK": return D7VK;
            case "DGVOODOO": return DGVOODOO;
            case "D8VK": return D8VK;
            case "VKD3D": return VKD3D;
            case "WINED3D": return WINED3D;
            case "CNC_DDRAW": return CNC_DDRAW;
            case "SOUNDFONT": return SOUNDFONT;
            case "VEGAS": return VEGAS;
            case "PANDXVK": return PANDXVK;
            default: return "0.0";
        }
    }
}