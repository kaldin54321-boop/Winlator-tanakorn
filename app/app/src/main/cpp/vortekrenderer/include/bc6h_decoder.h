#ifndef VORTEK_BC6H_DECODER_H
#define VORTEK_BC6H_DECODER_H

// BC6H decompression uses bcdec (vendored in bcdec.h, public domain / MIT).
// BC6H is signed/unsigned HDR RGB; the decoder target here is the shared
// 8-bit BGRA decompressed format, so the HDR range is clamped to [0,1].

static inline void BC6HDecoder_decodeBlock(const void* src, uint8_t* dst, int dstPitch, bool isSigned) {
    float rgb[4 * 4 * 3];
    bcdec_bc6h_float(src, rgb, 4 * 3, isSigned ? 1 : 0);

    for (int y = 0; y < 4; y++) {
        const float* srcRow = rgb + y * 12;
        uint8_t* dstRow = dst + y * dstPitch;
        for (int x = 0; x < 4; x++) {
            float r = srcRow[x * 3 + 0];
            float g = srcRow[x * 3 + 1];
            float b = srcRow[x * 3 + 2];
            if (!(r >= 0.0f)) r = 0.0f; else if (r > 1.0f) r = 1.0f;
            if (!(g >= 0.0f)) g = 0.0f; else if (g > 1.0f) g = 1.0f;
            if (!(b >= 0.0f)) b = 0.0f; else if (b > 1.0f) b = 1.0f;

            uint8_t* d = dstRow + x * 4;
            d[0] = (uint8_t)(b * 255.0f + 0.5f);
            d[1] = (uint8_t)(g * 255.0f + 0.5f);
            d[2] = (uint8_t)(r * 255.0f + 0.5f);
            d[3] = 255;
        }
    }
}

#endif
